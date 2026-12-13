@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package il.songsorter.app

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog as FullDialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import il.songsorter.core.*
import java.io.File
import java.text.DateFormat
import java.util.Date

private enum class Tab(val label: String, val icon: ImageVector) {
    SORT("סידור", Icons.Default.Tune), UNDO("שחזור", Icons.Default.History), MORE("עוד", Icons.Default.MoreHoriz)
}

/** מבודד כיוון: שם קובץ כמו "01.mp3" או נתיב מעורב לא יתהפך בתוך טקסט RTL. */
private fun iso(t: String) = "⁨$t⁩"
private fun isoPath(t: String) = il.songsorter.core.Text.bidiPath(t)

private fun bucketColor(b: Bucket) = when (b) {
    Bucket.READY -> StatusColors.ready; Bucket.REVIEW -> StatusColors.review
    Bucket.UNKNOWN -> StatusColors.unknown; Bucket.DUPLICATE -> StatusColors.duplicate; Bucket.SKIPPED -> StatusColors.skipped
}

private fun gb(bytes: Long) = if (bytes < 0) "" else "פנוי: ⁦%.1f GB⁩".format(bytes / 1_073_741_824.0)

// ------------------------------------------------------------------ מסגרת

@Composable
fun App(vm: AppViewModel) {
    var tab by remember { mutableStateOf(Tab.SORT) }
    val snack = remember { SnackbarHostState() }
    val msg = vm.message
    LaunchedEffect(msg) { if (msg != null) { snack.showSnackbar(msg, duration = SnackbarDuration.Long); vm.message = null } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshAccess() }
    BackHandler(enabled = vm.busy != Busy.None) { /* לא יוצאים באמצע פעולה */ }
    val inPreview = tab == Tab.SORT && vm.plan != null && vm.lastResult == null

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            // סרגל תחתון קומפקטי (48dp במקום 80dp): אייקון ותווית קטנה, בלי מחוון מעוגל
            if (!inPreview) Surface(color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().height(48.dp)) {
                    Tab.entries.forEach { t ->
                        val on = tab == t
                        val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        Column(Modifier.weight(1f).fillMaxHeight().clickable { tab = t }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                            Icon(t.icon, null, tint = color, modifier = Modifier.size(22.dp))
                            Text(t.label, color = color, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                Tab.SORT -> SortFlow(vm)
                Tab.UNDO -> HistoryScreen(vm)
                Tab.MORE -> MoreScreen(vm)
            }
            BusyOverlay(vm)
        }
    }
}

@Composable
private fun BusyOverlay(vm: AppViewModel) {
    val b = vm.busy
    if (b == Busy.None) return
    val (title, done, total) = when (b) {
        is Busy.Scanning -> Triple("סורק קבצים", b.done, b.total)
        is Busy.Applying -> Triple(if (vm.stopping) "עוצר אחרי הקובץ הנוכחי..." else "מבצע", b.done, b.total)
        is Busy.Analyzing -> Triple(b.label, b.done, b.total)
        else -> Triple("בונה תכנית", 0, 0)
    }
    val canStop = vm.stoppable && b !is Busy.Planning && !vm.stopping
    Dialog(title, done, total, onStop = if (canStop) ({ vm.requestStop() }) else null)
}

@Composable
private fun Dialog(title: String, done: Int, total: Int, onStop: (() -> Unit)? = null) {
    var confirmStop by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = {}, shape = MaterialTheme.shapes.large,
        confirmButton = { if (onStop != null) TextButton(onClick = { confirmStop = true }) { Text("עצור") } },
        title = { Text(title, style = MaterialTheme.typography.titleLarge) },
        text = {
            Column {
                if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                else LinearProgressIndicator(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape))
                Spacer(Modifier.height(12.dp))
                Text(if (total > 0) "$done מתוך $total" else "רגע...", style = MaterialTheme.typography.bodyMedium)
                Text("אפשר לכבות את המסך: העבודה ממשיכה ברקע", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
    )
    if (confirmStop && onStop != null) {
        AlertDialog(
            onDismissRequest = { confirmStop = false }, shape = MaterialTheme.shapes.large,
            title = { Text("לעצור באמצע?") },
            text = { Text("הקובץ הנוכחי יסתיים, והשאר לא יתחילו. מה שכבר הועבר נשמר ביומן, ואפשר לבטל אותו בלשונית שחזור.") },
            confirmButton = { Button(onClick = { confirmStop = false; onStop() }) { Text("עצור") } },
            dismissButton = { TextButton(onClick = { confirmStop = false }) { Text("להמשיך") } },
        )
    }
}

// ------------------------------------------------------------------ אבני בניין

@Composable
private fun ScreenHeader(title: String, sub: String? = null, actions: @Composable RowScope.() -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 2.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        actions()
    }
}

@Composable
private fun Panel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {
        Column(content = content)
    }
}

@Composable
private fun Label(t: String) = Text(t, Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 8.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)

@Composable
private fun Avatar(text: String, color: Color, size: Int = 40, icon: ImageVector? = null, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(color.copy(alpha = 0.14f)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, null, tint = color, modifier = Modifier.size((size * 0.5).dp))
        else Text(text, color = color, fontWeight = FontWeight.Bold, fontSize = (size * 0.4).sp)
    }
}

@Composable
private fun ListRow(icon: ImageVector, title: String, sub: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable () -> Unit = {}) {
    Row(
        Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        trailing()
    }
}

@Composable
private fun Divider() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

@Composable
private fun EmptyState(icon: ImageVector, title: String, sub: String) {
    Column(Modifier.fillMaxSize().padding(40.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Avatar("", MaterialTheme.colorScheme.primary, 64, icon)
        Spacer(Modifier.height(16.dp))
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

// ------------------------------------------------------------------ סידור: הגדרה, תצוגה, תוצאה

@Composable
private fun SortFlow(vm: AppViewModel) {
    val plan = vm.plan
    when {
        vm.lastResult != null -> ResultScreen(vm, vm.lastResult!!)
        plan != null -> PreviewScreen(vm, plan)
        else -> SetupScreen(vm)
    }
}

@Composable
private fun SetupScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    var picker by remember { mutableStateOf<String?>(null) }
    val s = vm.settings
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        ScreenHeader("מסדר שירים", "${vm.library.db.size} זמרים במאגר, הכל על המכשיר")
        if (!vm.hasAccess) {
            Surface(Modifier.padding(horizontal = 16.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.tertiaryContainer) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("נדרשת גישה לכל הקבצים", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        Text("אנדרואיד 11 דורש לאשר את זה כדי להעביר קבצים בין תיקיות וכרטיס SD.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onTertiaryContainer)
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = {
                            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                            runCatching { ctx.startActivity(i) }.onFailure { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
                        }) { Text("לאישור הגישה") }
                    }
                }
            }
        }

        Label("תיקיית קלט (מה לסרוק)")
        Panel {
            s.sources.forEachIndexed { i, src ->
                if (i > 0) Divider()
                ListRow(Icons.Default.Folder, iso(src.substringAfterLast('/').ifEmpty { src }), iso(src), trailing = {
                    IconButton(onClick = { vm.update { it.copy(sources = it.sources - src) } }) { Icon(Icons.Default.Close, "הסר") }
                })
            }
            if (s.sources.isNotEmpty()) Divider()
            ListRow(Icons.Default.Add, "בחירת תיקיית קלט", "אפשר להוסיף כמה תיקיות", onClick = { picker = "source" })
            vm.roots.forEachIndexed { i, r ->
                if (r !in s.sources) { Divider(); ListRow(if (i == 0) Icons.Default.Storage else Icons.Default.SdCard, if (i == 0) "כל הזיכרון הפנימי" else "כרטיס SD", gb(vm.freeBytes(r)), onClick = { vm.update { it.copy(sources = it.sources + r) } }) }
            }
        }

        Label("תיקיית פלט (לאן לסדר)")
        Panel { ListRow(Icons.Default.DriveFileMove, iso(s.destRoot.substringAfterLast('/').ifEmpty { "לא נבחר" }), iso(s.destRoot), onClick = { picker = "dest" }, trailing = { TextButton(onClick = { picker = "dest" }) { Text("שינוי") } }) }

        Label("איך לעבוד")
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ModeCard(Modifier.weight(1f), Icons.Default.Visibility, "עם תצוגה מקדימה", "רואים ומאשרים לפני שמשהו זז", !s.autoMode) { vm.update { it.copy(autoMode = false) } }
            ModeCard(Modifier.weight(1f), Icons.Default.AutoAwesome, "אוטומטי", "מסדר רק מה שהמערכת בטוחה בו", s.autoMode) { vm.update { it.copy(autoMode = true) } }
        }

        Spacer(Modifier.height(24.dp))
        Button(
            onClick = { vm.scan() }, enabled = vm.hasAccess && s.sources.isNotEmpty() && s.destRoot.isNotEmpty(),
            shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(54.dp),
        ) { Icon(Icons.Default.Search, null); Spacer(Modifier.width(8.dp)); Text(if (s.autoMode) "סרוק וסדר" else "סרוק", style = MaterialTheme.typography.titleMedium) }
        Text("כל פעולה נשמרת ביומן, ואפשר לבטל הכל. שום קובץ לא נמחק ולא נדרס.", Modifier.padding(horizontal = 20.dp, vertical = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    picker?.let { which ->
        FolderPicker(start = s.destRoot.ifEmpty { vm.roots.first() }, roots = vm.roots, onDismiss = { picker = null }, onPick = { dir ->
            if (which == "source") vm.update { it.copy(sources = (it.sources + dir).distinct()) } else vm.update { it.copy(destRoot = dir) }
            picker = null
        })
    }
}

@Composable
private fun ModeCard(modifier: Modifier, icon: ImageVector, title: String, sub: String, selected: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        modifier.clickable(onClick = onClick), shape = MaterialTheme.shapes.large,
        color = if (selected) c.primaryContainer else c.surface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.primary else c.outline),
    ) {
        Column(Modifier.padding(14.dp)) {
            Icon(icon, null, tint = if (selected) c.onPrimaryContainer else c.primary)
            Spacer(Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.titleSmall, color = if (selected) c.onPrimaryContainer else c.onSurface)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = if (selected) c.onPrimaryContainer else c.onSurfaceVariant)
        }
    }
}

private fun matches(item: PlanItem, q: String): Boolean {
    if (q.isBlank()) return true
    val k = Text.key(q)
    return Text.key(item.parsed.track.fileName).contains(k) || item.parsed.singers.any { Text.key(it).contains(k) } ||
        Text.key(item.parsed.title).contains(k) || (item.targetPath?.let { Text.key(it).contains(k) } ?: false) ||
        Text.key(item.parsed.track.folderName).contains(k)
}

@Composable
private fun PreviewScreen(vm: AppViewModel, plan: Plan) {
    var filter by remember { mutableStateOf<Bucket?>(null) }
    var query by remember { mutableStateOf("") }
    val selected = remember { mutableStateListOf<String>() }
    var editing by remember { mutableStateOf<List<PlanItem>?>(null) }
    var detailPath by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var searching by remember { mutableStateOf(false) }
    var pickOut by remember { mutableStateOf(false) }
    var sampling by remember { mutableStateOf<ReviewGroup?>(null) }
    val attention = { b: Bucket -> when (b) { Bucket.UNKNOWN -> 0; Bucket.REVIEW -> 1; Bucket.DUPLICATE -> 2; Bucket.READY -> 3; Bucket.SKIPPED -> 4 } }
    val shown = remember(plan, filter, query) { plan.items.filter { (filter == null || it.bucket == filter) && matches(it, query) }.sortedBy { attention(it.bucket) } }
    val listState = rememberLazyListState()
    val toMove = plan.toMove.size
    val selecting = selected.isNotEmpty()
    val warning = vm.spaceWarning()
    val c = MaterialTheme.colorScheme

    BackHandler(enabled = selecting) { selected.clear() }
    BackHandler(enabled = !selecting) { vm.discardPlan() }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            Row(Modifier.fillMaxWidth().background(c.primaryContainer).padding(horizontal = 4.dp).height(52.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { selected.clear() }) { Icon(Icons.Default.Close, "סגור בחירה") }
                Text("${selected.size} נבחרו", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                IconButton(onClick = { editing = plan.items.filter { it.source in selected } }) { Icon(Icons.Default.Edit, "הגדר זמר") }
                IconButton(onClick = { vm.setApprovedBulk(selected.toList(), true); selected.clear() }) { Icon(Icons.Default.DoneAll, "אשר") }
                IconButton(onClick = { vm.setApprovedBulk(selected.toList(), false); selected.clear() }) { Icon(Icons.Default.RemoveDone, "בטל אישור") }
            }
        } else {
            // שורת כלים אחת: כותרת קטנה, חיפוש שנפתח בלחיצה, ותפריט
            Row(Modifier.fillMaxWidth().height(52.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                if (searching) {
                    OutlinedTextField(
                        query, { query = it }, singleLine = true, placeholder = { Text("חיפוש שם, זמר או תיקייה") },
                        textStyle = MaterialTheme.typography.bodyMedium, shape = MaterialTheme.shapes.small,
                        modifier = Modifier.weight(1f).heightIn(min = 44.dp).padding(vertical = 2.dp),
                        trailingIcon = { IconButton(onClick = { query = ""; searching = false }) { Icon(Icons.Default.Close, "סגור חיפוש") } },
                    )
                } else {
                    IconButton(onClick = { vm.discardPlan() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") }
                    Text("תצוגה מקדימה", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { searching = true }) { Icon(Icons.Default.Search, "חיפוש") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "עוד") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("שינוי תיקיית פלט") }, leadingIcon = { Icon(Icons.Default.DriveFileMove, null) }, onClick = { menu = false; pickOut = true })
                        DropdownMenuItem(text = { Text("השוואה אקוסטית לקבצים לא מזוהים") }, leadingIcon = { Icon(Icons.Default.GraphicEq, null) }, onClick = { menu = false; vm.matchUnknownsAcoustically() })
                        DropdownMenuItem(text = { Text("סריקה מחדש") }, leadingIcon = { Icon(Icons.Default.Refresh, null) }, onClick = { menu = false; vm.scan() })
                    }
                }
            }
        }
        // פס יחסי דק + מסננים בשורה אחת
        Row(Modifier.fillMaxWidth().height(5.dp).background(c.surfaceVariant)) {
            Bucket.entries.forEach { b -> val n = plan.count(b); if (n > 0) Box(Modifier.weight(n.toFloat()).fillMaxHeight().background(bucketColor(b))) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = filter == null, onClick = { filter = null }, label = { Text("הכל ${plan.items.size}", maxLines = 1, softWrap = false) })
            Bucket.entries.forEach { b ->
                val n = plan.count(b)
                if (n > 0) FilterChip(
                    selected = filter == b, onClick = { filter = if (filter == b) null else b },
                    label = { Text("${b.label} $n", maxLines = 1, softWrap = false) },
                    leadingIcon = { Box(Modifier.size(8.dp).clip(CircleShape).background(bucketColor(b))) },
                )
            }
        }
        if ((filter == Bucket.REVIEW || filter == Bucket.DUPLICATE) && shown.isNotEmpty()) {
            Row(Modifier.padding(horizontal = 8.dp)) {
                TextButton(onClick = { vm.setApprovedBulk(shown.filter { it.targetPath != null }.map { it.source }, true) }) { Text("אשר את כל המוצגים") }
                TextButton(onClick = { vm.setApprovedBulk(shown.map { it.source }, false) }) { Text("בטל את כולם") }
            }
        }
        if (filter == Bucket.REVIEW) {
            val groups = remember(plan) { ReviewGroups.of(plan.items) }
            if (groups.isNotEmpty()) {
                // אישור אלבום שלם בלחיצה: זמר מוצע + תיקיית מקור משותפת
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    groups.forEach { g ->
                        val done = g.sources.all { s -> plan.items.firstOrNull { it.source == s }?.approved == true }
                        AssistChip(
                            // קבוצה שעוד לא אושרה: בדיקת מדגם של 3 קבצים במקום לאשר בעיוורון
                            onClick = { if (done) vm.setApprovedBulk(g.sources, false) else sampling = g },
                            label = { Text("${g.singer} · ${g.folder} (${g.sources.size})", maxLines = 1, softWrap = false) },
                            leadingIcon = { Icon(if (done) Icons.Default.CheckCircle else Icons.Default.DoneAll, null, Modifier.size(16.dp)) },
                        )
                    }
                }
            }
        }
        val needs = plan.count(Bucket.UNKNOWN) + plan.count(Bucket.REVIEW)
        if (filter == null && needs > 0) {
            Surface(Modifier.fillMaxWidth().clickable { filter = if (plan.count(Bucket.UNKNOWN) > 0) Bucket.UNKNOWN else Bucket.REVIEW }, color = c.tertiaryContainer) {
                Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, null, tint = c.onTertiaryContainer, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("$needs קבצים דורשים החלטה", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = c.onTertiaryContainer)
                    Text("הצג", style = MaterialTheme.typography.labelLarge, color = c.onTertiaryContainer)
                }
            }
        }
        if (warning != null) Text(warning, Modifier.fillMaxWidth().background(c.errorContainer).padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.bodySmall, color = c.onErrorContainer)
        Box(Modifier.weight(1f).fillMaxWidth()) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize().background(c.surface)) {
            if (shown.isEmpty()) item { Box(Modifier.fillMaxWidth().height(220.dp)) { EmptyState(Icons.Default.Search, "אין תוצאות", "נסה לשנות את החיפוש או הסינון") } }
            else {
                item { HorizontalDivider(color = c.outlineVariant) }
                items(shown, key = { it.source }) { item ->
                    PlanRow(
                        item, plan.settings.destRoot, selecting, item.source in selected, vm.playing == item.source,
                        onPlay = { vm.togglePlay(item.source) },
                        onClick = { if (selecting) { if (item.source in selected) selected.remove(item.source) else selected.add(item.source) } else detailPath = item.source },
                        onLong = { if (item.source !in selected) selected.add(item.source) },
                        onToggle = { vm.setApproved(item.source, it) },
                    )
                    Divider()
                }
            }
        }
        // הכפתור הצף מופיע כשהגלילה נעצרת ונעלם בזמן גלילה, כדי לא לתפוס מקום קבוע
        if (!listState.isScrollInProgress && !selecting && (toMove > 0 || plan.playlists.isNotEmpty()) && warning == null) {
            Box(Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                ExtendedFloatingActionButton(onClick = { confirm = true }, containerColor = c.primary, contentColor = c.onPrimary, icon = { Icon(Icons.Default.Done, null) }, text = { Text("בצע סידור · $toMove") })
            }
        }
        }
    }
    detailPath?.let { path ->
        val live = plan.items.firstOrNull { it.source == path }
        if (live == null) detailPath = null
        else TrackDetail(
            vm, live, plan.settings.destRoot, onClose = { detailPath = null },
            onEditSinger = { editing = listOf(live) },
        )
    }
    sampling?.let { g ->
        SampleDialog(vm, g, plan, onDismiss = { sampling = null }, onFullReview = { sampling = null; filter = Bucket.REVIEW; query = g.folder; searching = true })
    }
    if (pickOut) FolderPicker(start = vm.settings.destRoot.ifEmpty { vm.roots.first() }, roots = vm.roots, onDismiss = { pickOut = false }, onPick = { d -> vm.update { it.copy(destRoot = d) }; pickOut = false })
    editing?.let { items ->
        SingerDialog(vm.library.db, items, onDismiss = { editing = null }, onSave = { names -> vm.assignSingersBulk(items.map { it.source }, names); editing = null; selected.clear() })
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false }, shape = MaterialTheme.shapes.large,
            title = { Text("לבצע את הסידור?") },
            text = { Text("יועברו $toMove קבצים. שום קובץ לא נמחק ולא נדרס, וכל פעולה נשמרת ביומן. אפשר לבטל הכל בלשונית שחזור.") },
            confirmButton = { Button(onClick = { confirm = false; vm.apply() }) { Text("בצע") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("חזרה") } },
        )
    }
}

@Composable
private fun PlanRow(item: PlanItem, destRoot: String, selecting: Boolean, selected: Boolean, playing: Boolean, onPlay: () -> Unit, onClick: () -> Unit, onLong: () -> Unit, onToggle: (Boolean) -> Unit) {
    val c = MaterialTheme.colorScheme
    val color = bucketColor(item.bucket)
    val movable = item.targetPath != null && !item.inPlace
    val letter = item.parsed.singers.firstOrNull()?.let { Text.letterBucket(it) } ?: "?"
    val rel = item.targetPath?.removePrefix(destRoot.trimEnd('/') + "/")?.substringBeforeLast('/', "")?.ifEmpty { null }
    Row(
        Modifier.fillMaxWidth().background(if (selected) c.primaryContainer.copy(alpha = 0.6f) else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLong).padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            selecting -> Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) { Icon(if (selected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, tint = if (selected) c.primary else c.outline) }
            else -> Avatar(letter, color, 36, if (playing) Icons.Default.Pause else if (item.bucket == Bucket.DUPLICATE) Icons.Default.ContentCopy else null, onClick = onPlay)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val title = if (item.bucket == Bucket.UNKNOWN && item.parsed.singers.isEmpty()) iso(item.parsed.track.stem) else iso(item.parsed.title)
            Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val who = if (item.parsed.singers.isNotEmpty()) item.parsed.singers.joinToString(" ו") else "זמר לא מזוהה"
            Text(iso("$who  ·  מקור: ${item.parsed.track.folderName.ifEmpty { "/" }}"), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val extra = when (item.bucket) {
                Bucket.READY -> rel?.let { "יעד: $it" }
                Bucket.REVIEW -> "ודאות ${(item.parsed.confidence * 100).toInt()}%" + (item.parsed.reasons.firstOrNull { it.startsWith("סתירה") }?.let { " · $it" } ?: "") + (rel?.let { " · יעד: $it" } ?: "")
                Bucket.UNKNOWN -> "הקש כדי להגדיר זמר"
                Bucket.DUPLICATE -> item.note
                Bucket.SKIPPED -> item.note
            }
            if (extra != null) Text(iso(extra), style = MaterialTheme.typography.labelSmall, color = if (item.bucket == Bucket.READY) c.onSurfaceVariant else color, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (movable && !selecting) {
            IconButton(onClick = { onToggle(!item.approved) }) {
                Icon(if (item.approved) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, if (item.approved) "מאושר" else "לא מאושר", tint = if (item.approved) c.primary else c.outline)
            }
        }
    }
}

@Composable
private fun SingerDialog(db: SingerDb, items: List<PlanItem>, onDismiss: () -> Unit, onSave: (List<String>) -> Unit) {
    var query by remember { mutableStateOf("") }
    val chosen = remember { mutableStateListOf<String>().also { if (items.size == 1) it.addAll(items[0].parsed.singers) } }
    val suggestions = remember(query) {
        val q = Text.key(query)
        if (q.length < 2) emptyList() else db.singers.filter { Text.key(it).contains(q) }.take(6)
    }
    AlertDialog(
        onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large,
        title = { Text(if (items.size == 1) "מי הזמר?" else "הגדרת זמר ל-${items.size} קבצים") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (items.size == 1) Text(isoPath(items[0].parsed.track.path), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    chosen.forEach { s -> InputChip(selected = true, onClick = { chosen.remove(s) }, label = { Text(s) }, trailingIcon = { Icon(Icons.Default.Close, null, Modifier.size(16.dp)) }) }
                }
                OutlinedTextField(
                    query, { query = it }, label = { Text("חיפוש או שם חדש") }, singleLine = true, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth(),
                    // "סיום" במקלדת מוסיף את מה שהוקלד (במסך קטן ההצעות מוסתרות על ידי המקלדת)
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { db.resolveTyped(query)?.let { n -> if (n !in chosen && chosen.size < 3) chosen.add(n) }; query = "" }),
                )
                suggestions.forEach { s -> TextButton(onClick = { if (s !in chosen && chosen.size < 3) chosen.add(s); query = "" }) { Text(s) } }
                if (query.isNotBlank() && suggestions.none { Text.key(it) == Text.key(query) }) {
                    TextButton(onClick = { if (chosen.size < 3) chosen.add(query.trim()); query = "" }) { Text("הוסף \"${query.trim()}\" כזמר חדש") }
                }
                Text("עד 3 זמרים (דואט). הבחירה נשמרת במאגר שלך.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = { onSave(chosen.toList()) }, enabled = chosen.isNotEmpty()) { Text("שמור") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("ביטול") } },
    )
}

@Composable
private fun ResultScreen(vm: AppViewModel, r: ApplyResult) {
    val c = MaterialTheme.colorScheme
    // הצעה לשלוח לקחים: רק אם יש מה לשלוח, יש שרת, והמשתמש לא ביקש שלא נשאל. נשלח רק אחרי לחיצה על "שלח".
    val offer = remember(r) { vm.shareOffer() }
    var offerOpen by remember(r) { mutableStateOf(offer != null) }
    if (offerOpen && offer != null) ShareLessonsDialog(
        pack = offer,
        onSend = { offerOpen = false; vm.share(offer) },
        onLater = { offerOpen = false },
        onNever = { offerOpen = false; vm.update { it.copy(askToShare = false) } },
    )
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(36.dp))
        Avatar("", StatusColors.ready, 72, Icons.Default.Check)
        Spacer(Modifier.height(16.dp))
        Text("הסידור הושלם", style = MaterialTheme.typography.headlineSmall)
        Text("הכל נשמר ביומן ואפשר לבטל", style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        Panel {
            ListRow(Icons.Default.DriveFileMove, "${r.moved} קבצים הועברו")
            if (r.copied > 0) { Divider(); ListRow(Icons.Default.ContentCopy, "${r.copied} עותקים נוצרו") }
            if (r.journal.ops.any { it.type == OpType.TAG }) { Divider(); ListRow(Icons.Default.Sell, "${r.journal.ops.count { it.type == OpType.TAG }} קבצים עודכנו בתגיות") }
            if (r.failures.isNotEmpty()) { Divider(); ListRow(Icons.Default.Warning, "${r.failures.size} פעולות נכשלו", iso(r.failures.first())) }
        }
        if (vm.leftBehind > 0) {
            Spacer(Modifier.height(16.dp))
            Panel { ListRow(Icons.Default.Search, "${vm.leftBehind} קבצים נשארו לבדיקה", "לא מזוהים או לא בטוחים. הקש להמשך עליהם.", onClick = { vm.dismissResult(); vm.scan() }) }
        }
        Spacer(Modifier.height(16.dp))
        Panel {
            ListRow(Icons.AutoMirrored.Filled.Undo, "ביטול הסידור", "מחזיר כל קובץ למקום המקורי", onClick = { vm.history.firstOrNull { !it.rolledBack }?.let { vm.rollback(it) } })
            Divider()
            ListRow(Icons.Default.CleaningServices, "ניקוי תיקיות ריקות", "אפשר לבטל גם את זה", onClick = { vm.cleanEmptyFolders() })
        }
        Spacer(Modifier.height(20.dp))
        Button(onClick = { vm.dismissResult() }, shape = MaterialTheme.shapes.medium, modifier = Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(52.dp)) { Text("סידור חדש") }
    }
}

/** "האם אתה מוכן שנשתמש בלקחים מהפעילות שלך": קצר ופשוט, עם אפשרות לראות בדיוק מה יישלח. */
@Composable
private fun ShareLessonsDialog(pack: ContributionPack, onSend: () -> Unit, onLater: () -> Unit, onNever: () -> Unit) {
    var details by remember { mutableStateOf(false) }
    val items = pack.newSingers.map { "זמר חדש: $it" } + pack.aliases.map { "כינוי: ${it.alias} = ${it.singer}" } + pack.corrections.map { "${it.fileText} = ${it.singer}" }
    AlertDialog(
        onDismissRequest = onLater, shape = MaterialTheme.shapes.large, title = { Text("לעזור לשפר את הזיהוי?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("בזמן הסידור האפליקציה למדה ${items.size} דברים מהתיקונים שלך. אפשר לשלוח אותם עכשיו לשרת, זה לוקח כמה שניות, והזיהוי ישתפר לכולם בעדכון הבא.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                Text("נשלחים רק שמות זמרים וכינויים. בלי נתיבים, בלי שמות תיקיות ובלי שום פרט מזהה.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = { details = !details }) { Text(if (details) "הסתר" else "מה בדיוק יישלח?") }
                if (details) items.take(30).forEach { Text(iso(it), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 2.dp)) }
                if (details && items.size > 30) Text("ועוד ${items.size - 30}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = onSend) { Text("שלח") } },
        dismissButton = {
            Row { TextButton(onClick = onLater) { Text("לא עכשיו") }; TextButton(onClick = onNever) { Text("אל תשאל שוב") } }
        },
    )
}

// ------------------------------------------------------------------ שחזור

@Composable
private fun HistoryScreen(vm: AppViewModel) {
    var target by remember { mutableStateOf<JournalInfo?>(null) }
    Column(Modifier.fillMaxSize()) {
        ScreenHeader("שחזור", "כל סידור נשמר, ואפשר להחזיר אותו")
        if (vm.history.isEmpty()) { EmptyState(Icons.Default.History, "עוד לא בוצע סידור", "אחרי הסידור הראשון הוא יופיע כאן."); return@Column }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(vm.history, key = { it.id }) { h ->
                Panel(Modifier.padding(vertical = 5.dp)) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(h.createdAt)), style = MaterialTheme.typography.titleSmall)
                            Text(
                                listOfNotNull("${h.moves} הועברו".takeIf { h.moves > 0 }, "${h.copies} הועתקו".takeIf { h.copies > 0 }, "${h.tags} תגיות".takeIf { h.tags > 0 }).joinToString(" · ").ifEmpty { "ניקוי תיקיות" },
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (h.rolledBack) Text("שוחזר", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        else OutlinedButton(onClick = { target = h }, shape = MaterialTheme.shapes.small) { Text("בטל") }
                    }
                }
            }
        }
    }
    target?.let { h ->
        AlertDialog(
            onDismissRequest = { target = null }, shape = MaterialTheme.shapes.large, title = { Text("לבטל את הסידור הזה?") },
            text = { Text("הקבצים יחזרו למקום המקורי, ותיקיות שנוצרו ונשארו ריקות יימחקו. קובץ שכבר קיים במקום המקורי לא יידרס.") },
            confirmButton = { Button(onClick = { vm.rollback(h); target = null }) { Text("בטל סידור") } },
            dismissButton = { TextButton(onClick = { target = null }) { Text("חזרה") } },
        )
    }
}

// ------------------------------------------------------------------ עוד: העדפות וכלים

/** שורת הגדרה: כותרת, הערך הנוכחי, ולחיצה פותחת בחירה עם הסבר קצר לכל אפשרות. */
@Composable
private fun <T> PickRow(icon: ImageVector, title: String, options: List<Triple<T, String, String>>, selected: T, onSelect: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ListRow(icon, title, options.firstOrNull { it.first == selected }?.second, onClick = { open = true }, trailing = { Icon(Icons.Default.ChevronLeft, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) })
    if (open) AlertDialog(
        onDismissRequest = { open = false }, shape = MaterialTheme.shapes.large, title = { Text(title) },
        text = {
            Column {
                options.forEach { (v, name, desc) ->
                    Row(Modifier.fillMaxWidth().clickable { onSelect(v); open = false }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = v == selected, onClick = { onSelect(v); open = false })
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(name, style = MaterialTheme.typography.bodyLarge)
                            if (desc.isNotBlank()) Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("סגור") } },
    )
}

@Composable
private fun SwitchRow(label: String, sub: String? = null, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(label, style = MaterialTheme.typography.bodyLarge); if (sub != null) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun MoreScreen(vm: AppViewModel) {
    val s = vm.settings
    var addExcluded by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        ScreenHeader("עוד", "איך הסידור עובד, ועוד כמה כלים")

        Label("איך לסדר את השירים")
        Panel {
            PickRow(Icons.Default.SortByAlpha, "חלוקה לפי אות", listOf(
                Triple(AlphaMode.AUTO, "לפי הצורך", "רק כשיש יותר מ-25 זמרים"),
                Triple(AlphaMode.ALWAYS, "תמיד", "א / שם הזמר / שיר"),
                Triple(AlphaMode.NEVER, "אף פעם", "כל זמר בתיקייה משלו"),
            ), s.alpha) { v -> vm.update { it.copy(alpha = v) } }
            Divider()
            PickRow(Icons.Default.Album, "אלבומים", listOf(
                Triple(AlbumMode.KEEP_FOLDERS, "להשאיר אלבומים שלמים ביחד", ""),
                Triple(AlbumMode.TAGGED, "לפי האלבום שכתוב בקובץ", ""),
                Triple(AlbumMode.NONE, "בלי תיקיות אלבום", "כל השירים של הזמר ביחד"),
            ), s.albums) { v -> vm.update { it.copy(albums = v) } }
            Divider()
            PickRow(Icons.Default.Edit, "שם הקובץ", listOf(
                Triple(Naming.TITLE, "שם השיר בלבד", "למשל: ברכה.mp3"),
                Triple(Naming.SINGER_TITLE, "זמר - שיר", "למשל: מרדכי בן דוד - ברכה.mp3"),
                Triple(Naming.KEEP, "להשאיר כמו שהוא", "בלי לשנות את שם הקובץ"),
            ), s.naming) { v -> vm.update { it.copy(naming = v) } }
            Divider()
            PickRow(Icons.Default.Groups, "שיר של כמה זמרים", listOf(
                Triple(DuetPolicy.PRIMARY_PLUS_PLAYLIST, "אצל הזמר הראשון", "ואצל השני ברשימת השמעה, בלי לשכפל קבצים"),
                Triple(DuetPolicy.FOLDER, "תיקייה נפרדת לדואטים", ""),
                Triple(DuetPolicy.COPY_ALL, "עותק אצל כל אחד", "תופס יותר מקום"),
            ), s.duets) { v -> vm.update { it.copy(duets = v) } }
            Divider()
            PickRow(Icons.Default.HelpOutline, "קבצים שלא זוהו", listOf(
                Triple(UnknownPolicy.LEAVE, "להשאיר במקומם", "הכי בטוח"),
                Triple(UnknownPolicy.MOVE_TO_FOLDER, "להעביר לתיקיית 'לא מסודר'", "כדי שיהיו במקום אחד"),
            ), s.unknown) { v -> vm.update { it.copy(unknown = v) } }
            Divider()
            SwitchRow("לכתוב שם זמר ושיר בתוך הקובץ", "בקבצי MP3 בלבד. הפרטים הישנים נשמרים וחוזרים אם מבטלים את הסידור.", s.writeTags) { v -> vm.update { it.copy(writeTags = v) } }
            Divider()
            SwitchRow("להפריד לפי אורך (ניסיוני)", "קטעים קצרים, רינגטונים ומחרוזות ארוכות בתיקיות נפרדות", s.separateByLength) { v -> vm.update { it.copy(separateByLength = v) } }
        }

        Label("רמת ודאות")
        Panel {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text("מאומת: מ-${Math.round(s.autoThreshold * 100)}%", style = MaterialTheme.typography.bodyLarge)
                Text("קבצים בוודאות כזאת ומעלה מאושרים אוטומטית. מתחת לזה הם 'לבדיקה'. ככל שהסף גבוה יותר, יש יותר בדיקה ידנית.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(value = s.autoThreshold.toFloat(), onValueChange = { v -> vm.update { it.copy(autoThreshold = (Math.round(v * 20) / 20.0).coerceIn(0.6, 0.95)) } }, valueRange = 0.6f..0.95f)
            }
        }

        Label("תיקיות שהאפליקציה מדלגת עליהן")
        Panel {
            Text("הקלטות שיחה, וואטסאפ, טלגרם, רינגטונים והתראות מדולגים תמיד. אפשר להוסיף עוד תיקיות.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            s.excluded.forEach { e -> Divider(); ListRow(Icons.Default.Block, iso(e.substringAfterLast('/')), iso(e), trailing = { IconButton(onClick = { vm.update { it.copy(excluded = it.excluded - e) } }) { Icon(Icons.Default.Delete, "הסר") } }) }
            Divider()
            ListRow(Icons.Default.Add, "הוספת תיקייה", onClick = { addExcluded = true })
        }

        Label("כלים")
        Panel {
            ListRow(Icons.Default.GraphicEq, "רשימות לפי קצב השיר", "שקט, בינוני וקצבי. צריך לסרוק קודם.", onClick = { vm.analyzeMoods() })
            Divider()
            ListRow(Icons.Default.CleaningServices, "ניקוי תיקיות ריקות", "בתיקיית המקור ובתיקיית היעד. אפשר לבטל.", onClick = { vm.cleanEmptyFolders() })
            Divider()
            ListRow(Icons.Default.MergeType, "איחוד תיקיות זמר כפולות", "אותו זמר בכמה כתיבים בתיקיית היעד. אפשר לבטל.", onClick = { vm.consolidateSingerFolders() })
        }

        Label("מראה")
        Panel { SwitchRow("מצב כהה", null, s.theme == 2) { v -> vm.update { it.copy(theme = if (v) 2 else 1) } } }

        if (Uploader.configured) {
            Label("שיפור הזיהוי")
            Panel {
                SwitchRow("להציע לי לשלוח לקחים אחרי סידור", "אפשר לשלוח את מה שהאפליקציה למדה מהתיקונים שלך: שמות זמרים וכינויים בלבד. שום דבר לא נשלח בלי אישור שלך.", s.askToShare) { v -> vm.update { it.copy(askToShare = v) } }
                if (CommunityUpdater.configured) {
                    val info = vm.communityInfo
                    Divider()
                    ListRow(Icons.Default.CloudDownload, if (vm.communityBusy) "מוריד..." else "עדכון שמות זמרים מהקהילה",
                        if (info == null) "שמות שאושרו ידנית. נכנסים תמיד לבדיקה ולא משנים זמרים שכבר מוכרים."
                        else "${info.names} שמות, עודכן ${DateFormat.getDateInstance(DateFormat.SHORT).format(Date(info.updatedAt))}. תמיד לבדיקה.",
                        onClick = { vm.updateFromCommunity() })
                    if (info != null) {
                        Divider()
                        ListRow(Icons.AutoMirrored.Filled.Undo, "ביטול העדכון האחרון", if (info.hasPrevious) "חזרה לרשימה הקודמת" else "הסרת רשימת הקהילה", onClick = { vm.undoCommunityUpdate() })
                        Divider()
                        SwitchRow("להשתמש ברשימת הקהילה", "כשכבוי, האפליקציה מזהה רק לפי המאגר המובנה ומה שלימדת אותה.", s.useCommunity) { v -> vm.setUseCommunity(v) }
                    }
                }
            }
        }

        Text("מסדר שירים ${BuildConfig.VERSION_NAME}  ·  ${vm.singerCount} זמרים במאגר\nהכל קורה על המכשיר", Modifier.fillMaxWidth().padding(24.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
    if (addExcluded) FolderPicker(start = vm.roots.first(), roots = vm.roots, onDismiss = { addExcluded = false }, onPick = { d -> vm.update { it.copy(excluded = (it.excluded + d).distinct()) }; addExcluded = false })
}

// ------------------------------------------------------------------ בורר תיקיות/קבצים

@Composable
private fun FolderPicker(start: String, roots: List<String>, onDismiss: () -> Unit, onPick: (String) -> Unit) {
    var dir by remember { mutableStateOf(File(start).let { if (it.isDirectory) it else File(roots.first()) }) }
    var creating by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var createError by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableStateOf(0) }
    val children = remember(dir, refresh) {
        (dir.listFiles() ?: emptyArray()).filter { (it.isDirectory && !it.name.startsWith(".")) }
            .sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() }))
    }
    AlertDialog(
        onDismissRequest = onDismiss, shape = MaterialTheme.shapes.large,
        title = { Text("בחירת תיקייה") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    roots.forEachIndexed { i, r -> AssistChip(onClick = { dir = File(r) }, label = { Text(if (i == 0) "זיכרון" else "SD") }, leadingIcon = { Icon(if (i == 0) Icons.Default.Storage else Icons.Default.SdCard, null, Modifier.size(16.dp)) }) }
                }
                Text(isoPath(dir.path), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                LazyColumn(Modifier.heightIn(max = 340.dp)) {
                    item { dir.parentFile?.let { p -> ListRow(Icons.AutoMirrored.Filled.ArrowBack, "למעלה", onClick = { dir = p }) } }
                    items(children, key = { it.path }) { f ->
                        ListRow(Icons.Default.Folder, iso(f.name), onClick = { dir = f })
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { onPick(dir.path.replace('\\', '/')) }) { Text("בחר תיקייה זו") } },
        dismissButton = {
            Row {
                TextButton(onClick = { creating = true; newName = ""; createError = null }) { Icon(Icons.Default.Add, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("תיקייה חדשה") }
                TextButton(onClick = onDismiss) { Text("ביטול") }
            }
        },
    )
    if (creating) {
        AlertDialog(
            onDismissRequest = { creating = false }, shape = MaterialTheme.shapes.large, title = { Text("תיקייה חדשה") },
            text = {
                Column {
                    Text(isoPath(dir.path), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(newName, { newName = it; createError = null }, label = { Text("שם התיקייה") }, singleLine = true, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                    if (createError != null) Text(createError!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(enabled = newName.isNotBlank(), onClick = {
                    val clean = Text.sanitizeFileName(newName.trim())
                    val f = File(dir, clean)
                    when {
                        f.exists() && f.isDirectory -> { dir = f; creating = false }
                        f.exists() -> createError = "כבר קיים קובץ בשם הזה"
                        f.mkdirs() -> { dir = f; refresh++; creating = false }
                        else -> createError = "לא ניתן ליצור את התיקייה"
                    }
                }) { Text("צור ופתח") }
            },
            dismissButton = { TextButton(onClick = { creating = false }) { Text("ביטול") } },
        )
    }
}


// ------------------------------------------------------------------ דף פרטים לקובץ

private fun fmtSize(b: Long) = if (b >= 1_048_576) "%.1f MB".format(b / 1_048_576.0) else "%d KB".format(b / 1024)
private fun fmtDur(sec: Double?) = sec?.let { "%d:%02d".format(it.toInt() / 60, it.toInt() % 60) } ?: "לא ידוע"

@Composable
private fun TrackDetail(vm: AppViewModel, item: PlanItem, destRoot: String, onClose: () -> Unit, onEditSinger: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val p = item.parsed
    val t = p.track
    var editTitle by remember { mutableStateOf(false) }
    val movable = item.targetPath != null && !item.inPlace
    val color = bucketColor(item.bucket)

    FullDialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnBackPress = true)) {
        Surface(Modifier.fillMaxSize(), color = c.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "חזרה") }
                    Text("פרטי הקובץ", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    IconButton(onClick = { vm.togglePlay(t.path) }) { Icon(if (vm.playing == t.path) Icons.Default.Pause else Icons.Default.PlayArrow, "נגן") }
                }
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                    // סטטוס
                    Panel {
                        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).clip(CircleShape).background(color))
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(item.bucket.label + " · ודאות ${(p.confidence * 100).toInt()}%", style = MaterialTheme.typography.titleSmall, color = color)
                                Text(if (item.bucket == Bucket.READY) "זוהה בביטחון. אפשר לשנות ידנית." else "לא אומת: בדוק ואשר, או תקן.", style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
                            }
                            if (movable) Switch(checked = item.approved, onCheckedChange = { vm.setApproved(item.source, it) })
                        }
                    }

                    Label("מה האפליקציה הבינה")
                    Panel {
                        DetailRow("זמר/ים", if (p.singers.isEmpty()) "לא מזוהה" else p.singers.joinToString(" ו"), onEdit = onEditSinger, note = if (p.newNames.isNotEmpty()) "לא במאגר: ${p.newNames.joinToString(", ")}" else null)
                        Divider()
                        DetailRow("שם השיר", p.title, onEdit = { editTitle = true }, note = if (vm.hasTitleOverride(t.path)) "נערך ידנית" else null)
                        if (p.album != null) { Divider(); DetailRow("אלבום", p.album!!) }
                        Divider()
                        DetailRow("סוג", p.kind.label)
                        if (p.conflict) { Divider(); DetailRow("סתירה", "תגית ושם הקובץ מצביעים על זמרים שונים") }
                    }

                    Label("למה (ראיות)")
                    Panel {
                        if (p.reasons.isEmpty()) Text("לא נמצאה ראיה לזמר.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
                        p.reasons.forEachIndexed { i, r -> if (i > 0) Divider(); Text(iso(r), Modifier.padding(horizontal = 16.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium) }
                    }

                    Label("מה כתוב בקובץ")
                    Panel {
                        DetailRow("שם קובץ", iso(t.fileName))
                        Divider(); DetailRow("תיקייה", isoPath(t.folderPath))
                        Divider(); DetailRow("תגית שם שיר", t.tagTitle ?: "אין")
                        Divider(); DetailRow("תגית זמר", t.tagArtist ?: "אין")
                        if (t.tagAlbumArtist != null) { Divider(); DetailRow("תגית זמר אלבום", t.tagAlbumArtist!!) }
                        Divider(); DetailRow("תגית אלבום", t.tagAlbum ?: "אין")
                        if (t.tagTrack != null) { Divider(); DetailRow("מספר רצועה", t.tagTrack.toString()) }
                        Divider(); DetailRow("משך", fmtDur(t.durationSec))
                        Divider(); DetailRow("איכות", listOfNotNull(t.extension.uppercase().ifEmpty { null }, t.bitrateKbps?.let { "$it kbps" }, fmtSize(t.sizeBytes)).joinToString(" · "))
                        if (t.youtubeId != null) { Divider(); DetailRow("מזהה יוטיוב", t.youtubeId!!) }
                    }

                    Label("לאן יועבר")
                    Panel {
                        val target = item.targetPath
                        DetailRow("יעד", if (target == null) "יישאר במקום" else iso(target.removePrefix(destRoot.trimEnd('/') + "/")))
                        item.extraCopies.forEach { Divider(); DetailRow("עותק נוסף", iso(it.removePrefix(destRoot.trimEnd('/') + "/"))) }
                        val itemNote = item.note
                        if (itemNote != null) { Divider(); DetailRow("הערה", itemNote) }
                        if (item.bucket == Bucket.DUPLICATE) {
                            Divider()
                            ListRow(Icons.Default.CallSplit, "אינם כפולים", "הקובץ יסודר כרגיל, והזוג לא יסומן שוב בסריקות הבאות", onClick = { vm.markNotDuplicate(item.source) })
                        }
                    }
                }
            }
        }
    }
    if (editTitle) {
        var text by remember { mutableStateOf(p.title) }
        AlertDialog(
            onDismissRequest = { editTitle = false }, shape = MaterialTheme.shapes.large, title = { Text("עריכת שם השיר") },
            text = { OutlinedTextField(text, { text = it }, singleLine = false, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { Button(onClick = { vm.setTitle(t.path, text); editTitle = false }) { Text("שמור") } },
            dismissButton = { TextButton(onClick = { vm.setTitle(t.path, ""); editTitle = false }) { Text("חזרה לשם המקורי") } },
        )
    }
}

/** בדיקת מדגם לקבוצה: 3 קבצים (תמיד כולל הכי פחות ודאי). הכל נכון = כל הקבוצה מאושרת. טעות אחת = בדיקה אחד אחד. */
@Composable
private fun SampleDialog(vm: AppViewModel, g: ReviewGroup, plan: Plan, onDismiss: () -> Unit, onFullReview: () -> Unit) {
    val samples = remember(g) { ReviewSamples.pick(g, plan.items) }
    val ok = remember(g) { mutableStateListOf<Boolean>().apply { repeat(samples.size) { add(false) } } }
    AlertDialog(
        onDismissRequest = { vm.stopPlayback(); onDismiss() }, shape = MaterialTheme.shapes.large,
        title = { Text("בדיקת מדגם: ${g.singer}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("${g.sources.size} קבצים מהתיקייה ${iso(g.folder)}. סמן כל קובץ שהזמר שלו נכון.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                samples.forEachIndexed { i, smp ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = ok[i], onCheckedChange = { v -> ok[i] = v })
                        Column(Modifier.weight(1f)) {
                            Text(iso(smp.parsed.title), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(iso(smp.parsed.track.fileName), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { vm.togglePlay(smp.source) }) { Icon(if (vm.playing == smp.source) Icons.Default.Pause else Icons.Default.PlayArrow, "נגן") }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                vm.stopPlayback()
                when (ReviewSamples.verdict(ok.toList())) {
                    ReviewSamples.Verdict.APPROVE_ALL -> { vm.setApprovedBulk(g.sources, true); onDismiss() }
                    ReviewSamples.Verdict.FULL_REVIEW -> onFullReview()
                }
            }) { Text(if (ok.all { it }) "לאשר את כל ה-${g.sources.size}" else "לבדוק אחד אחד") }
        },
        dismissButton = { TextButton(onClick = { vm.stopPlayback(); onDismiss() }) { Text("סגור") } },
    )
}

@Composable
private fun DetailRow(label: String, value: String, onEdit: (() -> Unit)? = null, note: String? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(iso(value), style = MaterialTheme.typography.bodyMedium)
            if (note != null) Text(iso(note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
        }
        if (onEdit != null) TextButton(onClick = onEdit) { Icon(Icons.Default.Edit, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("עריכה") }
    }
}
