@file:OptIn(ExperimentalMaterial3Api::class)

package il.songsorter.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import il.songsorter.core.*
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class Tab(val label: String) { SCAN("סריקה"), PREVIEW("תצוגה"), HISTORY("שחזור"), COMMUNITY("קהילה"), SETTINGS("הגדרות") }

private fun bucketColor(b: Bucket) = when (b) {
    Bucket.READY -> StatusColors.ready; Bucket.REVIEW -> StatusColors.review
    Bucket.UNKNOWN -> StatusColors.unknown; Bucket.DUPLICATE -> StatusColors.duplicate
}

@Composable
fun App(vm: AppViewModel) {
    var tab by remember { mutableStateOf(Tab.SCAN) }
    val snack = remember { SnackbarHostState() }
    val msg = vm.message
    LaunchedEffect(msg) { if (msg != null) { snack.showSnackbar(msg, duration = SnackbarDuration.Long); vm.message = null } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshAccess() }
    LaunchedEffect(vm.plan) { if (vm.plan != null && tab == Tab.SCAN) tab = Tab.PREVIEW }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t }, label = { Text(t.label, fontSize = 11.sp) },
                        icon = {
                            Icon(when (t) {
                                Tab.SCAN -> Icons.Default.Home; Tab.PREVIEW -> Icons.Default.List; Tab.HISTORY -> Icons.Default.Refresh
                                Tab.COMMUNITY -> Icons.Default.Share; Tab.SETTINGS -> Icons.Default.Settings
                            }, null)
                        },
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            when (tab) {
                Tab.SCAN -> ScanScreen(vm)
                Tab.PREVIEW -> PreviewScreen(vm)
                Tab.HISTORY -> HistoryScreen(vm)
                Tab.COMMUNITY -> CommunityScreen(vm)
                Tab.SETTINGS -> SettingsScreen(vm)
            }
            BusyOverlay(vm.busy)
        }
    }
}

@Composable
private fun BusyOverlay(b: Busy) {
    if (b == Busy.None) return
    val (title, done, total) = when (b) {
        is Busy.Scanning -> Triple("סורק קבצים", b.done, b.total)
        is Busy.Applying -> Triple("מבצע", b.done, b.total)
        is Busy.Analyzing -> Triple("מנתח קצב", b.done, b.total)
        else -> Triple("מעבד", 0, 0)
    }
    AlertDialog(onDismissRequest = {}, confirmButton = {}, title = { Text(title) }, text = {
        Column {
            if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
            Text(if (total > 0) "$done מתוך $total" else "רגע...")
            Text("אפשר להשאיר את המסך דלוק עד הסיום", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    })
}

@Composable
private fun Header(text: String, sub: String? = null) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
        if (sub != null) Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
    }
}

// ------------------------------------------------------------------ סריקה

@Composable
private fun ScanScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    var picker by remember { mutableStateOf<String?>(null) } // "source" או "dest"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("מסדר שירים", "עובד כולו על המכשיר, בלי אינטרנט")
        if (!vm.hasAccess) {
            Card(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)) {
                Column(Modifier.padding(14.dp)) {
                    Text("נדרשת גישה לכל הקבצים", fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                    Text("כדי להעביר קבצים בין תיקיות וכרטיס SD במהירות, אנדרואיד 11 דורש לאשר \"גישה לכל הקבצים\" לאפליקציה.", fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        val i = runCatching { Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")) }.getOrNull()
                        runCatching { ctx.startActivity(i) }.onFailure { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                    }) { Text("לאישור הגישה") }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        SectionTitle("תיקיות לסריקה")
        vm.settings.sources.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
                IconButton(onClick = { vm.update { it.copy(sources = it.sources - s) } }) { Icon(Icons.Default.Close, "הסר") }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { picker = "source" }) { Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text("הוסף תיקייה") }
            vm.roots.forEach { r ->
                if (r !in vm.settings.sources) TextButton(onClick = { vm.update { it.copy(sources = it.sources + r) } }) { Text(if (r.contains("emulated") || r == vm.roots.first()) "כל הזיכרון" else "כרטיס SD") }
            }
        }
        SectionTitle("יעד הסידור")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(vm.settings.destRoot.ifEmpty { "לא נבחר" }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 13.sp)
            OutlinedButton(onClick = { picker = "dest" }) { Text("בחר") }
        }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = { vm.scan() }, enabled = vm.hasAccess && vm.settings.sources.isNotEmpty() && vm.settings.destRoot.isNotEmpty(),
            modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(52.dp),
        ) { Text("סרוק ובנה תכנית סידור", fontSize = 16.sp) }
        Text("שום קובץ לא זז בשלב הזה. קודם תראה תצוגה מקדימה ותאשר.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Text("מאגר הזמרים: ${vm.library.db.size} זמרים", Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
    }
    picker?.let { which ->
        FolderPicker(start = vm.settings.destRoot.ifEmpty { vm.roots.first() }, roots = vm.roots, onDismiss = { picker = null }, onPick = { dir ->
            if (which == "source") vm.update { it.copy(sources = (it.sources + dir).distinct()) } else vm.update { it.copy(destRoot = dir) }
            picker = null
        })
    }
}

@Composable
private fun SectionTitle(t: String) = Text(t, Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.primary, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, fontSize = 13.sp)

// ------------------------------------------------------------------ תצוגה מקדימה

@Composable
private fun PreviewScreen(vm: AppViewModel) {
    val plan = vm.plan
    if (plan == null) { EmptyState("אין תכנית עדיין", "סרוק קבצים בלשונית הראשונה כדי לראות כאן את הסידור המוצע."); return }
    var filter by remember { mutableStateOf<Bucket?>(null) }
    var editing by remember { mutableStateOf<PlanItem?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val shown = remember(plan, filter) { if (filter == null) plan.items else plan.items.filter { it.bucket == filter } }
    val toMove = plan.toMove.size

    Column(Modifier.fillMaxSize()) {
        Header("תצוגה מקדימה", "${plan.items.size} קבצים. שום דבר לא זז עד שתאשר.")
        Row(Modifier.padding(horizontal = 12.dp).verticalScroll(rememberScrollState(), enabled = false), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("הכל") })
            Bucket.entries.forEach { b ->
                FilterChip(selected = filter == b, onClick = { filter = if (filter == b) null else b }, label = { Text("${b.label} ${plan.count(b)}", fontSize = 12.sp) },
                    leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(bucketColor(b))) })
            }
        }
        if (filter == Bucket.REVIEW || filter == Bucket.DUPLICATE) {
            Row(Modifier.padding(horizontal = 12.dp)) {
                TextButton(onClick = { vm.approveAll(filter!!, true) }) { Text("אשר הכל כאן") }
                TextButton(onClick = { vm.approveAll(filter!!, false) }) { Text("בטל הכל כאן") }
            }
        }
        Surface(Modifier.weight(1f).padding(horizontal = 10.dp).padding(top = 6.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.source }) { item -> PlanRow(item, onEdit = { editing = item }, onToggle = { vm.setApproved(item.source, it) }); HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { confirm = true }, enabled = toMove > 0 || plan.playlists.isNotEmpty(), modifier = Modifier.weight(1f).height(50.dp)) { Text("בצע סידור ($toMove)") }
        }
    }
    editing?.let { item ->
        SingerDialog(vm.library.db, item, onDismiss = { editing = null }, onSave = { names -> vm.assignSingers(item.source, names); editing = null })
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("לבצע את הסידור?") },
            text = { Text("יועברו $toMove קבצים. שום קובץ לא נמחק ולא נדרס. כל פעולה נשמרת ביומן, ואפשר לבטל הכל בלשונית שחזור.") },
            confirmButton = { Button(onClick = { confirm = false; vm.apply() }) { Text("בצע") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("חזרה") } },
        )
    }
}

@Composable
private fun PlanRow(item: PlanItem, onEdit: () -> Unit, onToggle: (Boolean) -> Unit) {
    val movable = item.targetPath != null && !item.inPlace
    Row(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 6.dp, start = 4.dp, end = 10.dp).size(10.dp).clip(CircleShape).background(bucketColor(item.bucket)))
        Column(Modifier.weight(1f)) {
            Text(item.parsed.track.fileName, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val to = when {
                item.bucket == Bucket.UNKNOWN && item.parsed.singers.isEmpty() -> "לא ידוע. הקש לבחירת זמר"
                item.targetPath != null -> item.targetPath!!.removePrefix(item.targetPath!!.substringBefore("/Music/", "").let { if (it.isEmpty()) "" else "$it/Music/" })
                else -> item.parsed.singers.joinToString(" ו")
            }
            Text(to, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val extra = listOfNotNull(item.note, item.parsed.reasons.firstOrNull()?.takeIf { item.bucket != Bucket.READY }, "ודאות ${(item.parsed.confidence * 100).toInt()}%".takeIf { item.bucket == Bucket.REVIEW })
            if (extra.isNotEmpty()) Text(extra.joinToString(" • "), fontSize = 11.sp, color = bucketColor(item.bucket))
        }
        if (movable) Checkbox(checked = item.approved, onCheckedChange = onToggle)
    }
}

@Composable
private fun SingerDialog(db: SingerDb, item: PlanItem, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var query by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<String>().also { it.addAll(item.parsed.singers) } }
    val suggestions = remember(query) {
        val q = Text.key(query)
        if (q.length < 2) emptyList() else db.singers.filter { Text.key(it).contains(q) }.take(8)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("מי הזמר?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(item.parsed.track.fileName, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                chosen.forEach { s -> InputChip(selected = true, onClick = { chosen.remove(s) }, label = { Text(s) }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) }) }
                OutlinedTextField(query, { query = it }, label = { Text("חיפוש או שם חדש") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                suggestions.forEach { s -> TextButton(onClick = { if (s !in chosen && chosen.size < 3) chosen.add(s); query = "" }) { Text(s) } }
                if (query.isNotBlank() && suggestions.none { Text.key(it) == Text.key(query) }) {
                    TextButton(onClick = { if (chosen.size < 3) chosen.add(query.trim()); query = "" }) { Text("הוסף \"${query.trim()}\" כזמר חדש") }
                }
                Text("אפשר לבחור עד 3 זמרים (דואט). הבחירה נשמרת במאגר שלך.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onSave(chosen.toList()) }, enabled = chosen.isNotEmpty()) { Text("שמור") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

// ------------------------------------------------------------------ שחזור

@Composable
private fun HistoryScreen(vm: AppViewModel) {
    var target by remember { mutableStateOf<JournalInfo?>(null) }
    Column(Modifier.fillMaxSize()) {
        Header("שחזור", "כל סידור נשמר ביומן. אפשר להחזיר הכל בלחיצה אחת.")
        if (vm.history.isEmpty()) { EmptyState("עוד לא בוצע סידור", "אחרי סידור ראשון הוא יופיע כאן."); return@Column }
        LazyColumn(Modifier.fillMaxSize().padding(horizontal = 10.dp)) {
            items(vm.history, key = { it.id }) { h ->
                Card(Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(h.createdAt)), fontWeight = androidx.compose.ui.text.font.FontWeight.Medium)
                            Text("${h.moves} הועברו" + (if (h.copies > 0) ", ${h.copies} הועתקו" else "") + (if (h.tags > 0) ", ${h.tags} תגיות" else ""), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (h.rolledBack) Text("שוחזר", color = MaterialTheme.colorScheme.onSurfaceVariant) else OutlinedButton(onClick = { target = h }) { Text("בטל סידור") }
                    }
                }
            }
        }
    }
    target?.let { h ->
        AlertDialog(
            onDismissRequest = { target = null }, title = { Text("לבטל את הסידור הזה?") },
            text = { Text("${h.moves} קבצים יחזרו למקום המקורי, ותיקיות שנוצרו ונשארו ריקות יימחקו. קובץ שכבר נוצר במקום המקורי לא יידרס.") },
            confirmButton = { Button(onClick = { vm.rollback(h); target = null }) { Text("בטל סידור") } },
            dismissButton = { TextButton(onClick = { target = null }) { Text("חזרה") } },
        )
    }
}

// ------------------------------------------------------------------ קהילה

@Composable
private fun CommunityScreen(vm: AppViewModel) {
    val pending = remember(vm.learned) { vm.pendingEntries() }
    val selected = remember(vm.learned) { mutableStateListOf<LearnedEntry>().also { it.addAll(pending) } }
    var importing by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<ContributionPack?>(null) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("קהילה", "עזרה לציבור, רק אם תרצה")
        Text(
            "כל פעם שאתה מתקן זמר, המאגר שלך על המכשיר לומד אותו מיד. אפשר גם לשתף את מה שלמדת, כדי שהאפליקציה תזהה טוב יותר אצל כולם. " +
                "נשלחים רק שמות זמרים, כינויים וטקסט שם קובץ שתבחר בעצמך. לא נשלחים נתיבים, שמות תיקיות, תגיות או כל פרט אחר על המכשיר.",
            Modifier.padding(horizontal = 16.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SectionTitle("מה למדת וטרם שותף (${pending.size})")
        if (pending.isEmpty()) Text("אין עדיין תיקונים לשתף.", Modifier.padding(horizontal = 16.dp), fontSize = 13.sp)
        pending.forEach { e ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = e in selected, onCheckedChange = { if (it) selected.add(e) else selected.remove(e) })
                Column {
                    Text(when (e.kind) { LearnedEntry.Kind.NEW_SINGER -> "זמר חדש: ${e.singer}"; LearnedEntry.Kind.ALIAS -> "כינוי: ${e.text} = ${e.singer}"; LearnedEntry.Kind.CORRECTION -> "${e.text} = ${e.singer}" }, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { preview = vm.buildPack(selected.toSet()) }, enabled = selected.isNotEmpty()) { Text("תצוגה מקדימה") }
            OutlinedButton(onClick = { importing = true }) { Text("ייבוא חבילה") }
        }
        if (!Uploader.available) Text("גרסה זו נבנתה בלי הרשאת אינטרנט בכוונה. ייצא קובץ והעבר אותו ממכשיר אחר.", Modifier.padding(16.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    preview?.let { pack ->
        AlertDialog(
            onDismissRequest = { preview = null }, title = { Text("זה בדיוק מה שיישלח") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(pack.toJson(), fontSize = 11.sp) } },
            confirmButton = {
                Row {
                    TextButton(onClick = { val p = vm.exportPack(pack); vm.message = if (p != null) "נשמר בקובץ: $p" else "השמירה נכשלה"; preview = null }) { Text("שמור כקובץ") }
                    if (Uploader.available) Button(onClick = { vm.upload(pack); preview = null }, enabled = vm.settings.endpoint.startsWith("https://")) { Text("שלח") }
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("ביטול") } },
        )
    }
    if (importing) FolderPicker(start = "/storage/emulated/0/Download", roots = vm.roots, files = true, onDismiss = { importing = false }, onPick = { path -> importing = false; vm.message = vm.importPack(File(path)) })
}

// ------------------------------------------------------------------ הגדרות

@Composable
private fun <T> Choice(title: String, options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SectionTitle(title)
    options.forEach { (v, label) ->
        Row(Modifier.fillMaxWidth().clickable { onSelect(v) }.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = v == selected, onClick = { onSelect(v) }); Text(label, fontSize = 14.sp)
        }
    }
}

@Composable
private fun SwitchRow(label: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label, fontSize = 14.sp); if (sub != null) Text(sub, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingsScreen(vm: AppViewModel) {
    val s = vm.settings
    var addExcluded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Header("הגדרות")
        SwitchRow("תיקיות לפי אות (א / זמר)", checked = s.alpha, onChange = { v -> vm.update { it.copy(alpha = v) } })
        Choice("אלבומים", AlbumMode.entries.map { it to it.label }, s.albums) { v -> vm.update { it.copy(albums = v) } }
        Choice("שמות קבצים", Naming.entries.map { it to it.label }, s.naming) { v -> vm.update { it.copy(naming = v) } }
        Choice("דואטים", DuetPolicy.entries.map { it to it.label }, s.duets) { v -> vm.update { it.copy(duets = v) } }
        Choice("קבצים בלי זמר מזוהה", UnknownPolicy.entries.map { it to it.label }, s.unknown) { v -> vm.update { it.copy(unknown = v) } }
        SectionTitle("אפשרויות")
        SwitchRow("הפרדה לפי אורך", "רינגטונים וקטעים קצרים, ומחרוזות ושיעורים ארוכים, בתיקיות נפרדות", s.separateByLength) { v -> vm.update { it.copy(separateByLength = v) } }
        SwitchRow("כתיבת תגיות לקובצי MP3", "מתקן ומוסיף שם זמר ושיר בתוך הקובץ. התגית הישנה נשמרת וחוזרת בביטול סידור.", s.writeTags) { v -> vm.update { it.copy(writeTags = v) } }
        Choice("מראה", listOf(0 to "לפי המכשיר", 1 to "בהיר", 2 to "כהה"), s.theme) { v -> vm.update { it.copy(theme = v) } }
        SectionTitle("תיקיות שמוחרגות")
        Text("מוחרגות תמיד: הקלטות שיחה, וואטסאפ, טלגרם, רינגטונים, התראות, Android ותיקיות עם .nomedia", Modifier.padding(horizontal = 16.dp), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        s.excluded.forEach { e ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(e, Modifier.weight(1f), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { vm.update { it.copy(excluded = it.excluded - e) } }) { Icon(Icons.Default.Delete, "הסר") }
            }
        }
        OutlinedButton(onClick = { addExcluded = true }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("הוסף תיקייה להחרגה") }
        SectionTitle("כלים")
        OutlinedButton(onClick = { vm.analyzeMoods() }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("ניתוח קצב ורשימות מצב רוח") }
        Text("מנתח את קצב השירים שנסרקו (BPM) ויוצר 3 רשימות השמעה: שקט, בינוני וקצבי. אורך זמן, כחצי שנייה לשיר.", Modifier.padding(horizontal = 16.dp, vertical = 4.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (Uploader.available) {
            SectionTitle("שרת קהילה (אופציונלי)")
            OutlinedTextField(s.endpoint, { v -> vm.update { it.copy(endpoint = v.trim()) } }, label = { Text("כתובת https לשליחת תרומות") }, singleLine = true, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth())
            SwitchRow("שליחה ב-Wi-Fi בלבד", checked = s.wifiOnly, onChange = { v -> vm.update { it.copy(wifiOnly = v) } })
        }
        Text("מסדר שירים ${BuildConfig.VERSION_NAME}", Modifier.padding(16.dp), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    if (addExcluded) FolderPicker(start = vm.roots.first(), roots = vm.roots, onDismiss = { addExcluded = false }, onPick = { d -> vm.update { it.copy(excluded = (it.excluded + d).distinct()) }; addExcluded = false })
}

@Composable
private fun EmptyState(title: String, sub: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(sub, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, fontSize = 13.sp)
    }
}

// ------------------------------------------------------------------ בורר תיקיות/קבצים

@Composable
private fun FolderPicker(start: String, roots: List<String>, files: Boolean = false, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var dir by remember { mutableStateOf(File(start).let { if (it.isDirectory) it else File(roots.first()) }) }
    val children = remember(dir) {
        (dir.listFiles() ?: emptyArray()).filter { (it.isDirectory && !it.name.startsWith(".")) || (files && it.isFile && it.extension.equals("json", true)) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (files) "בחר קובץ חבילה (json)" else "בחר תיקייה") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    roots.forEachIndexed { i, r -> AssistChip(onClick = { dir = File(r) }, label = { Text(if (i == 0) "זיכרון" else "SD") }) }
                }
                Text(dir.path, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    item { dir.parentFile?.let { p -> TextButton(onClick = { dir = p }) { Icon(Icons.Default.ArrowBack, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("למעלה") } } }
                    items(children, key = { it.path }) { f ->
                        TextButton(onClick = { if (f.isDirectory) dir = f else onPick(f.path) }, modifier = Modifier.fillMaxWidth()) {
                            Text(f.name + if (f.isDirectory) "/" else "", Modifier.fillMaxWidth(), textAlign = TextAlign.Start, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        },
        confirmButton = { if (!files) Button(onClick = { onPick(dir.path.replace('\\', '/')) }) { Text("בחר תיקייה זו") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}
