package il.songsorter.app

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // סריקה והעברה של אלפי קבצים לוקחות זמן: המסך נשאר דלוק בזמן שהאפליקציה פתוחה
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent { SongSorterTheme(vm.settings.theme) { App(vm) } }
    }
}
