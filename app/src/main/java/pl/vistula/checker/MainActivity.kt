package pl.vistula.checker

import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.core.view.get
import androidx.core.view.size
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.function.Consumer
import java.util.function.IntConsumer
import kotlin.math.max
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import pl.vistula.checker.core.AccountRole
import pl.vistula.checker.core.CampusAffiliation
import pl.vistula.checker.core.LessonTime
import pl.vistula.checker.core.OAuth
import pl.vistula.checker.core.StudentServices
import pl.vistula.checker.core.TaskTools
import pl.vistula.checker.ui.AccountScreenController
import pl.vistula.checker.ui.ApiErrorUi
import pl.vistula.checker.ui.ApiExplorerController
import pl.vistula.checker.ui.TabSections
import pl.vistula.checker.ui.Tabs
import pl.vistula.checker.ui.Tone
import pl.vistula.checker.ui.Appearance
import pl.vistula.checker.ui.AttendanceScreenController
import pl.vistula.checker.ui.CampusGuideController
import pl.vistula.checker.ui.GpaSimulatorController
import pl.vistula.checker.ui.GradesScreenController
import pl.vistula.checker.ui.HistoryScreenController
import pl.vistula.checker.ui.HomeScreenController
import pl.vistula.checker.ui.Language
import pl.vistula.checker.ui.MoreScreenController
import pl.vistula.checker.ui.NewsScreenController
import pl.vistula.checker.ui.PaymentsScreenController
import pl.vistula.checker.ui.ReleaseUpdatesDialog
import pl.vistula.checker.ui.ScheduleScreenController
import pl.vistula.checker.ui.ScheduleScrollView
import pl.vistula.checker.ui.StudentCardsController
import pl.vistula.checker.ui.StudentDocumentsController
import pl.vistula.checker.ui.SwipeNavigationView
import pl.vistula.checker.ui.TasksScreenController
import pl.vistula.checker.ui.UiHelper
import pl.vistula.checker.widget.QuickStatusWidget
import pl.vistula.checker.widget.TodayScheduleWidget

/**
 * Main application activity orchestrating modular screen controllers, navigation, and background sync.
 */
class MainActivity : AppCompatActivity() {
    private val io: ExecutorService = Executors.newSingleThreadExecutor()
    private var state: JSONObject = JSONObject()
    private var catalog: JSONArray = JSONArray()
    private var catalogLoaded: Boolean = false
    private var catalogLoading: Boolean = false
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private var navigation: BottomNavigationView? = null
    private var welcomeStep = -1
    private lateinit var scroll: ScrollView
    private var swipeRefresh: SwipeRefreshLayout? = null
    private var detectedPin: String = ""
    private lateinit var progress: TextView
    private var demo: Boolean = false
    private var demoChanged: Boolean = false
    private var busy: Boolean = false
    private val refreshing = java.util.concurrent.atomic.AtomicBoolean(false)
    private var refreshingUi: Boolean = false

    /** False until the saved state has been read once; an OAuth return link waits for it. */
    private var stateLoaded: Boolean = false
    private var vaultResetOffered: Boolean = false
    private var mobileActivationDialog: androidx.appcompat.app.AlertDialog? = null
    private var tab: Int = 0

    // State preserved across configuration changes
    private var simTargetGpa: Double = 4.50
    private var simRemainingEcts: Double = 30.0
    private val history = pl.vistula.checker.ui.HistoryUiState()
    private val grades = pl.vistula.checker.ui.GradesUiState()
    fun gradeSemesterExpansion(): MutableMap<String, Boolean> = grades.semesterExpansion

    private val tasks = pl.vistula.checker.ui.TasksUiState()
    private var pendingCalendar: String? = null
    private val schedule = pl.vistula.checker.ui.ScheduleUiState()
    private var newsQuery: String = ""
    private var attendanceFilter: String = pl.vistula.checker.ui.AttendanceFilter.ALL
    private var documentQuery: String = ""
    private var demoPlanDays: Int = pl.vistula.checker.core.TimetableLoader.MAX_DAYS
    private var renderedMinute: Long = 0
    private var loadingState: Boolean = false
    private var settingsPage: String? = null
    private var demoCampus: String = "0000"

    // API catalog state
    private val api = pl.vistula.checker.ui.ApiExplorerState()
    private lateinit var pendingFiles: PendingFilesModel
    private var uploadBytes: ByteArray?
        get() = pendingFiles.upload
        set(value) { pendingFiles.upload = value }
    private var exportResponse: UsosClient.Response?
        get() = pendingFiles.export
        set(value) { pendingFiles.export = value }
    private var mailDocument: ((android.net.Uri) -> Unit)? = null
    private val selectMailFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val callback = mailDocument
        mailDocument = null
        if (uri != null && callback != null && tab == Tabs.USOSMAIL) {
            if (uri.scheme != "content" || uri.authority.isNullOrBlank() ||
                uri.authority == packageName || uri.authority?.startsWith("$packageName.") == true) {
                error(getString(R.string.error_invalid_document_uri))
            } else callback(uri)
        }
    }

    fun selectMailAttachment(callback: (android.net.Uri) -> Unit) {
        mailDocument = callback
        selectMailFile.launch(arrayOf("*/*"))
    }

    private val selectUpload = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onDocumentResult(21, result.resultCode, result.data)
    }
    private val createExport = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onDocumentResult(22, result.resultCode, result.data)
    }
    private val createCalendar = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onDocumentResult(23, result.resultCode, result.data)
    }
    private val createStudyBackup = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onDocumentResult(24, result.resultCode, result.data)
    }
    private val openStudyBackup = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onDocumentResult(25, result.resultCode, result.data)
    }

    private lateinit var repository: Repository

    /** What [PlatonFlow] and [TasksFlow] may use from this Activity. */
    private val host: FlowHost = object : FlowHost {
        override val activity: MainActivity get() = this@MainActivity
        override val repository: Repository get() = this@MainActivity.repository
        override var state: JSONObject
            get() = this@MainActivity.state
            set(value) {
                this@MainActivity.state = value
            }
        override val isDemo: Boolean get() = demo
        override val isBusy: Boolean get() = busy
        override val rootView: View get() = root
        override fun connected(): Boolean = this@MainActivity.connected()
        override fun render() = this@MainActivity.render()
        override fun navigate(tab: Int) = this@MainActivity.navigate(tab)
        override fun <T> runTask(job: () -> T, done: (T) -> Unit) = task(Job { job() }, Done { done(it) })
        override fun showError(message: String) = error(message)
    }

    // Created during construction on purpose: PlatonFlow registers an activity-result launcher.
    private val platon = PlatonFlow(host)
    private val tasksFlow = TasksFlow(host, platon)
    private val studentPrefs by lazy { StudentPrefs(this) }
    private val handler: Handler = Handler(Looper.getMainLooper())
    private val refresh: Runnable = object : Runnable {
        override fun run() {
            if (!busy &&
                api.currentMethod == null &&
                tab in REFRESHABLE_TABS &&
                currentFocus !is EditText
            ) {
                load()
            }
            handler.postDelayed(this, 30000)
        }
    }

    override fun onCreate(bundle: Bundle?) {
        Appearance.apply(this)
        super.onCreate(bundle)
        ReleaseUpdateWorker.schedule(applicationContext)
        DeadlineWorker.schedule(applicationContext)
        pendingFiles = ViewModelProvider(this, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                require(modelClass == PendingFilesModel::class.java)
                return PendingFilesModel() as T
            }
        })[PendingFilesModel::class.java]
        repository = Repository(this)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (busy) return
                    if (tab == Tabs.ACCOUNT && settingsPage != null && settingsPage != "overview") {
                        openAccountPage(null)
                    } else if (api.currentMethod != null) {
                        api.closeMethod()
                        render()
                    } else if (tab != Tabs.HOME) {
                        navigate(if (tab == Tabs.HISTORY || tab == Tabs.GRADES || tab == Tabs.SCHEDULE || tab == Tabs.MORE) 0 else 6)
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        )
        tasks.order = studentPrefs.taskOrder
            ?.takeIf { it in pl.vistula.checker.ui.TasksUiState.ORDERS } ?: pl.vistula.checker.ui.TasksUiState.ORDER_DUE
        grades.order = studentPrefs.gradeOrder
            ?.takeIf { it in pl.vistula.checker.ui.GradesUiState.ORDERS } ?: pl.vistula.checker.ui.GradesUiState.ORDER_NAME
        schedule.mode = studentPrefs.calendarMode
        api.favorites = HashSet(
            getSharedPreferences("api_catalog", MODE_PRIVATE).getStringSet("favorites", emptySet()) ?: emptySet()
        )

        if (bundle != null) {
            welcomeStep = bundle.getInt("welcomeStep", -1)
            settingsPage = bundle.getString("settingsPage")
            demoCampus = bundle.getString("demoCampus", "0000")
            demo = bundle.getBoolean("demo")
            demoChanged = bundle.getBoolean("demoChanged")
            tab = bundle.getInt("tab")
            history.restore(bundle)
            grades.restore(bundle)
            schedule.restore(bundle)
            demoPlanDays = bundle.getInt("demoPlanDays", pl.vistula.checker.core.TimetableLoader.MAX_DAYS)
            tasks.restore(bundle)
            pendingCalendar = bundle.getString("pendingCalendar")
            newsQuery = bundle.getString("newsQuery", "")
            attendanceFilter = pl.vistula.checker.ui.AttendanceFilter.statusOrAll(bundle.getString("attendanceFilter"))
            documentQuery = bundle.getString("documentQuery", "")
            api.restore(bundle)
            try {
                tasksFlow.demoTasks = JSONArray(bundle.getString("demoTasks", "[]"))
            } catch (ignored: JSONException) {
            }
            simTargetGpa = bundle.getDouble("simTargetGpa", 4.50)
            simRemainingEcts = bundle.getDouble("simRemainingEcts", 30.0)
        } else if (intent.getBooleanExtra("showHistory", false)) {
            tab = 1
            history.filter = historyFilter(intent)
        } else if (intent.hasExtra("tab")) {
            tab = Tabs.fromExternal(intent.getIntExtra("tab", 0))
        }

        schedule.focusCurrent = bundle == null && tab == Tabs.SCHEDULE
        setContentView(R.layout.activity_main)
        root = findViewById(R.id.main_root)
        progress = findViewById(R.id.progress_text)
        swipeRefresh = findViewById(R.id.swipe_refresh)
        scroll = findViewById(R.id.main_scroll)
        content = findViewById(R.id.main_content)
        navigation = findViewById(R.id.bottom_navigation)
        navigation?.let { nav ->
            for (i in 0 until nav.menu.size) {
                val item = nav.menu[i]
                item.contentDescription = item.title
                item.tooltipText = item.title
            }
            run {
                val parent = nav.parent as LinearLayout
                val position = parent.indexOfChild(nav)
                val outerParams = nav.layoutParams
                parent.removeView(nav)
                val viewport = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    isFillViewport = true
                    background = nav.background
                    clipToOutline = true
                    addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                        (view.background?.mutate() as? android.graphics.drawable.GradientDrawable)?.cornerRadius = view.height / 2f
                    }
                }
                nav.background = null
                viewport.addView(nav, android.widget.FrameLayout.LayoutParams(-1, -2))
                parent.addView(viewport, position, outerParams)
                root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    val available = (root.width - root.paddingLeft - root.paddingRight - UiHelper.dp(this, 24)).coerceAtLeast(0)
                    val viewportWidth = minOf(available, UiHelper.dp(this, 560))
                    val params = viewport.layoutParams as LinearLayout.LayoutParams
                    if (params.width != viewportWidth) {
                        params.width = viewportWidth; params.gravity = android.view.Gravity.CENTER_HORIZONTAL
                        viewport.layoutParams = params
                    }
                    val width = max(viewportWidth, UiHelper.dp(this, 48) * nav.menu.size)
                    if (nav.layoutParams.width != width) {
                        nav.minimumWidth = width
                        nav.layoutParams = nav.layoutParams.apply { this.width = width }
                    }
                    (nav as? SwipeNavigationView)?.setTabScrolling(width > viewportWidth)
                }
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            root.setPadding(bars.left, bars.top, bars.right, max(bars.bottom, keyboard.bottom))
            setNavigationVisible(!(welcomeStep >= 0 && !demo), insets.isVisible(WindowInsetsCompat.Type.ime()))
            WindowInsetsCompat.CONSUMED
        }

        swipeRefresh?.setColorSchemeColors(getColor(R.color.app_accent))
        swipeRefresh?.setOnRefreshListener {
            if (connected()) {
                if (tab == Tabs.GRADES && !demo) refreshGrades() else sync()
            } else {
                swipeRefresh?.isRefreshing = false
                Toast.makeText(this, R.string.refresh_offline, Toast.LENGTH_SHORT).show()
            }
        }

        navigation?.setOnItemSelectedListener { item ->
            if (busy) return@setOnItemSelectedListener false
            when (item.itemId) {
                R.id.nav_item_home -> navigate(Tabs.HOME)
                R.id.nav_item_grades -> navigate(Tabs.GRADES)
                R.id.nav_item_plan -> navigate(Tabs.SCHEDULE)
                R.id.nav_item_history -> navigate(Tabs.HISTORY)
                R.id.nav_item_more -> navigate(Tabs.MORE)
            }
            true
        }

        (navigation as? SwipeNavigationView)?.setOnTabSwipe { direction ->
            if (busy) return@setOnTabSwipe
            val tabs = intArrayOf(0, 5, 2, 1, 6)
            val current = when (tab) {
                Tabs.HOME -> 0
                Tabs.SCHEDULE -> 1
                Tabs.GRADES -> 2
                Tabs.HISTORY -> 3
                else -> 4
            }
            val next = current + direction
            if (next in tabs.indices) navigate(tabs[next])
        }

        navigation?.setOnItemReselectedListener { item ->
            if (busy) return@setOnItemReselectedListener
            if (item.itemId == R.id.nav_item_more && tab != Tabs.MORE) navigate(Tabs.MORE)
            else scroll.smoothScrollTo(0, 0)
        }

        task(
            {
                repository.read()
            },
            { result ->
                setLoadedState(result)
                stateLoaded = true
                val welcome = getSharedPreferences("welcome", MODE_PRIVATE)
                if (!welcome.getBoolean("seen", false)) {
                    if (state.optString("token").isNotEmpty() || state.optString("key").isNotEmpty()) {
                        welcome.edit { putBoolean("seen", true) }
                    } else if (!demo) {
                        welcomeStep = welcome.getInt("step", 0).coerceIn(0, 1)
                    }
                }
                ensureSchedule()
                val method = api.currentMethod
                if (method != null) {
                    showMethod(method)
                    return@task
                }
                render()
                showReleaseUpdatesIfRequested()
            }
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("welcomeStep", welcomeStep)
        outState.putString("settingsPage", settingsPage)
        outState.putString("demoCampus", demoCampus)
        outState.putString("documentQuery", documentQuery)
        api.save(outState)
        schedule.save(outState)
        outState.putDouble("simTargetGpa", simTargetGpa)
        outState.putDouble("simRemainingEcts", simRemainingEcts)
        super.onSaveInstanceState(outState)
        outState.putBoolean("demo", demo)
        outState.putBoolean("demoChanged", demoChanged)
        outState.putInt("tab", tab)
        history.save(outState)
        grades.save(outState)
        tasks.save(outState)
        outState.putInt("demoPlanDays", demoPlanDays)
        outState.putString("pendingCalendar", pendingCalendar)
        outState.putString("newsQuery", newsQuery)
        outState.putString("attendanceFilter", attendanceFilter)
        outState.putString("demoTasks", tasksFlow.demoTasks.toString())
    }

    public override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOAuthCallback(intent)
        if (busy) return
        showReleaseUpdatesIfRequested()
        if (intent.getBooleanExtra("showHistory", false)) {
            history.open(historyFilter(intent))
            navigate(Tabs.HISTORY)
        } else if (intent.hasExtra("tab")) {
            navigate(Tabs.fromExternal(intent.getIntExtra("tab", 0)))
        }
    }

    /** Finishes the OAuth login with the verifier from the callback link or the typed PIN, then runs the first sync. */
    private fun confirmLogin(pin: String) {
        task(
            {
                repository.finish(pin)
                repository.read()
            },
            { s ->
                state = s
                detectedPin = ""
                settingsPage = null
                demo = false
                tab = 0
                ensureSchedule()
                render()
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
                }
                sync()
            }
        )
    }

    /**
     * USOS returns the user through `usoschecker://oauth?oauth_token=...&oauth_verifier=...`. The link is untrusted input:
     * it is used only when it carries the pending request token, once; anything else falls back to the PIN field.
     *
     * The link is kept until the saved state has been read and no task is running. Android may stop the app while the
     * browser is open, and then the link arrives before the pending request token is known; handling it at once
     * would drop a valid login.
     */
    private fun handleOAuthCallback(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != OAUTH_SCHEME || uri.host != OAUTH_HOST) return
        if (!stateLoaded || busy) return
        intent.data = null
        val pending = state.optString("requestToken")
        val token = uri.getQueryParameter("oauth_token").orEmpty()
        val verifier = uri.getQueryParameter("oauth_verifier").orEmpty().trim().replace(WHITESPACE, "")
        if (pending.isEmpty() || connected() || token != pending || !verifier.matches(PIN_SHAPE)) {
            Toast.makeText(this, R.string.login_callback_ignored, Toast.LENGTH_LONG).show()
            return
        }
        confirmLogin(verifier)
    }

    private fun showReleaseUpdatesIfRequested() {
        if (!intent.getBooleanExtra(ReleaseUpdates.SHOW_UPDATES, false)) return
        intent.removeExtra(ReleaseUpdates.SHOW_UPDATES)
        ReleaseUpdatesDialog.show(this)
    }

    override fun onResume() {
        super.onResume()
        io.execute { ClassReminderReceiver.scheduleNext(applicationContext) }
        handleOAuthCallback(intent)
        if (::content.isInitialized && tab == Tabs.TASKS) platon.autoSync()
        handler.removeCallbacks(refresh)
        handler.postDelayed(refresh, 30000)
        if (::content.isInitialized && !busy && tab in REFRESHABLE_TABS) {
            load()
        }
        if (tab == Tabs.ACCOUNT && state.optString("requestToken").isNotEmpty() && !connected()) {
            checkClipboardForPin()
        }
        if (::content.isInitialized && !busy && tab == Tabs.ACCOUNT && settingsPage == "settings.notifications") render()
    }

    override fun onPause() {
        mobileActivationDialog?.dismiss()
        mobileActivationDialog = null
        super.onPause()
        handler.removeCallbacks(refresh)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 10) {
            io.execute { ClassReminderReceiver.scheduleNext(applicationContext) }
            DeadlineWorker.refresh(applicationContext)
        }
        if (requestCode == 11) ReleaseUpdateWorker.schedule(applicationContext)
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(refresh)
        io.shutdown()
    }

    private class PendingFilesModel : ViewModel() {
        var export: UsosClient.Response? = null
        var upload: ByteArray? = null
        override fun onCleared() { export = null; upload = null }
    }

    fun navigate(target: Int) {
        navigate(target, true)
    }

    fun openScheduleDate(date: String) {
        schedule.select(date)
        navigate(Tabs.SCHEDULE, false)
    }

    fun selectScheduleDay(date: String) {
        schedule.mode = "day"
        openScheduleDate(date)
    }

    fun hasSelectedScheduleDay(): Boolean = schedule.dateSelected

    private fun navigate(target: Int, focusCurrent: Boolean) {
        welcomeStep = -1
        if (target != tab && tab == Tabs.USOSMAIL) {
            mailFilter = ""
            mailQuery = ""
        }
        if (target != tab) settingsPage = null
        if (target != tab) {
            val focused = currentFocus
            focused?.clearFocus()
            val keyboard = getSystemService(InputMethodManager::class.java)
            keyboard?.hideSoftInputFromWindow(root.windowToken, 0)
        }
        schedule.focusCurrent = focusCurrent && target == Tabs.SCHEDULE && tab != Tabs.SCHEDULE
        if (schedule.focusCurrent) schedule.dateSelected = false
        api.closeMethod()
        tab = target
        scroll.scrollTo(0, 0)
        render()
        if (target == Tabs.TASKS) platon.autoSync()
        if (!demo && !busy) {
            if (target == Tabs.CAMPUS_GUIDE && connected() && System.currentTimeMillis() - (studentServices().optJSONObject("affiliation")?.optLong("attemptAt") ?: 0L) > 24 * 60 * 60_000L) {
                refreshStudentServices("affiliation")
                return
            }
            val targetSections = TabSections.forTab(target, AccountRole.lecturer(serviceAccountState()))
            val section = targetSections.firstOrNull()
            if (target == Tabs.NEWS && !connected() && CampusAffiliation.selected(state).isEmpty()) return
            val services = studentServices()
            val staleSections = targetSections.filter { candidate ->
                val allowed = StudentServiceLoader.isScopeOptional(candidate) ||
                    StudentServices.hasScope(state.optString("scopes"), StudentServiceLoader.requiredScope(candidate))
                if (candidate == "cards" && (state.optBoolean("authorizationError") ||
                        state.optLong("retryAt") > System.currentTimeMillis())) return@filter false
                val keys = if (candidate == "cards") listOf("mcard", "physicalCards") else listOf(candidate)
                allowed && keys.any { key ->
                    System.currentTimeMillis() - (services.optJSONObject(key)?.optLong("attemptAt") ?: 0L) > 15 * 60_000L
                }
            }
            if (section != null && (section == "news" || connected()) && staleSections.isNotEmpty()) {
                refreshStudentServices(*staleSections.toTypedArray())
            }
        }
    }

    private fun setNavigationVisible(visible: Boolean, keyboardVisible: Boolean = ViewCompat.getRootWindowInsets(root)?.isVisible(WindowInsetsCompat.Type.ime()) == true) {
        val nav = navigation ?: return
        val visibility = if (visible && !keyboardVisible) View.VISIBLE else View.GONE
        nav.visibility = visibility
        (nav.parent as? HorizontalScrollView)?.visibility = visibility
    }

    fun render() {
        // Consumer key/secret, API Explorer sensitive parameters and the PIN stay out of screenshots and recents.
        if (tab == Tabs.ACCOUNT || tab == Tabs.API) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        if (isDestroyed) return
        renderedMinute = System.currentTimeMillis() / 60000
        content.removeAllViews()
        setScheduleNavigation(null)
        val gutter = max(16, (resources.configuration.screenWidthDp - 560) / 2)
        content.setPadding(
            UiHelper.dp(this, gutter),
            UiHelper.dp(this, if (tab == Tabs.SCHEDULE) 0 else 12),
            UiHelper.dp(this, gutter),
            UiHelper.dp(this, 24)
        )
        if (welcomeStep >= 0 && !demo && state.optString("token").isEmpty()) {
            setNavigationVisible(false)
            pl.vistula.checker.ui.WelcomeScreenController.render(this, content)
            return
        }
        setNavigationVisible(true)
        navigation?.let { nav ->
            val navMenuId = when (tab) {
                Tabs.HOME -> R.id.nav_item_home
                Tabs.GRADES -> R.id.nav_item_grades
                Tabs.SCHEDULE -> R.id.nav_item_plan
                Tabs.HISTORY -> R.id.nav_item_history
                else -> R.id.nav_item_more
            }
            nav.menu.findItem(navMenuId).isChecked = true
            (nav.parent as? HorizontalScrollView)?.let { viewport ->
                nav.post {
                    nav.findViewById<View>(navMenuId)?.let { item ->
                        // A zero-distance smooth scroll still starts a fling animation in
                        // HorizontalScrollView and can consume the next tap or swipe.
                        val target = if (nav.width > viewport.width) item.left - (viewport.width - item.width) / 2 else 0
                        viewport.scrollTo(target.coerceAtLeast(0), 0)
                    }
                }
            }
        }

        try {
            if (demo) content.addView(UiHelper.text(this, getString(R.string.demo_banner_note), 11, Tone.MUTED, false).apply {
                tag = "demo_banner"
                gravity = android.view.Gravity.CENTER
                setPadding(0, 0, 0, UiHelper.dp(this@MainActivity, 8))
            })

            when (tab) {
                Tabs.LECTURER -> pl.vistula.checker.ui.SeparatedScreensController.renderLecturerCourses(this, content, serviceAccountState(), studentServices())
                Tabs.LECTURER_GROUPS -> pl.vistula.checker.ui.SeparatedScreensController.renderLecturerGroups(this, content, serviceAccountState(), studentServices())
                Tabs.LECTURER_TESTS -> pl.vistula.checker.ui.SeparatedScreensController.renderLecturerTests(this, content, serviceAccountState(), studentServices())
                Tabs.LECTURER_MEETINGS -> pl.vistula.checker.ui.SeparatedScreensController.renderLecturerMeetings(this, content, serviceAccountState(), studentServices())
                Tabs.LECTURER_ATTENDANCE -> pl.vistula.checker.ui.SeparatedScreensController.renderLecturerAttendance(this, content, serviceAccountState(), studentServices())
                Tabs.LECTURER_SURVEYS -> pl.vistula.checker.ui.SeparatedScreensController.renderLecturerSurveys(this, content, serviceAccountState(), studentServices())
                Tabs.LECTURER_THESES -> pl.vistula.checker.ui.SeparatedScreensController.renderLecturerTheses(this, content, serviceAccountState(), studentServices())
                Tabs.REGISTRATIONS -> pl.vistula.checker.ui.SeparatedScreensController.renderRegistrations(this, content, studentServices())
                Tabs.EXAMS -> pl.vistula.checker.ui.SeparatedScreensController.renderExams(this, content, studentServices())
                Tabs.PROGRAMMES -> pl.vistula.checker.ui.SeparatedScreensController.renderProgrammes(this, content, studentServices())
                Tabs.THESES -> pl.vistula.checker.ui.SeparatedScreensController.renderTheses(this, content, studentServices())
                Tabs.USOSMAIL -> pl.vistula.checker.ui.SeparatedScreensController.renderUsosmail(this, content, studentServices())
                Tabs.SURVEYS -> pl.vistula.checker.ui.SeparatedScreensController.renderSurveys(this, content, studentServices())
                Tabs.STATEMENTS -> pl.vistula.checker.ui.SeparatedScreensController.renderStatements(this, content, studentServices())
                Tabs.PLACEMENT_TESTS -> pl.vistula.checker.ui.SeparatedScreensController.renderPlacementTests(this, content, studentServices())
                Tabs.SLIPS -> pl.vistula.checker.ui.SeparatedScreensController.renderSlips(this, content, studentServices())
                Tabs.ACADEMIC_CALENDAR -> pl.vistula.checker.ui.SeparatedScreensController.renderAcademicCalendar(this, content, studentServices())
                Tabs.CAMPUS_DIRECTORY -> pl.vistula.checker.ui.SeparatedScreensController.renderCampusDirectory(this, content, studentServices())
                Tabs.GUIDE_AND_DORMS -> pl.vistula.checker.ui.SeparatedScreensController.renderGuideAndDorms(this, content, studentServices())
                Tabs.MOBILITY -> pl.vistula.checker.ui.SeparatedScreensController.renderMobility(this, content, studentServices())
                Tabs.ACADEMIC_EXTRAS -> pl.vistula.checker.ui.SeparatedScreensController.renderRegistrations(this, content, studentServices())
                Tabs.STAFF_DIRECTORY -> pl.vistula.checker.ui.StaffDirectoryController.render(this, content, studentServices())
                Tabs.CARDS -> StudentCardsController.render(
                    this,
                    content,
                    if (demo) JSONObject().put("user", "Aleksandra Nowak · DEMO") else state,
                    studentServices()
                )
                Tabs.DOCUMENTS -> StudentDocumentsController.render(this, content, state, studentServices())
                Tabs.HOME -> HomeScreenController.render(this, content, display(), state, demo, tasksFlow.demoTasks) { lessonDetails(it) }
                Tabs.HISTORY -> HistoryScreenController.render(
                    this,
                    content,
                    display(),
                    history.filter,
                    history.query,
                    demo,
                    { f ->
                        history.filter = f
                        render()
                    },
                    { q -> history.query = q },
                    { sync() }
                )
                Tabs.GRADES -> renderGrades()
                Tabs.API -> renderApiExplorer()
                Tabs.ACCOUNT -> renderAccount()
                Tabs.SCHEDULE -> renderSchedule()
                Tabs.MORE -> MoreScreenController.render(this, content)
                Tabs.TASKS -> TasksScreenController.render(
                    this,
                    content,
                    personalTasks(),
                    tasks.filter,
                    tasks.order,
                    tasks.query,
                    { tf ->
                        tasks.filter = tf
                        render()
                    },
                    { to ->
                        tasks.order = to
                        studentPrefs.taskOrder = to
                        render()
                    },
                    { tq -> tasks.query = tq },
                    tasksFlow.callback()
                )
                Tabs.PAYMENTS -> PaymentsScreenController.render(this, content, display(), state, connected(), studentServices()) { refreshStudentServices("payments", "remittances") }
                Tabs.GPA_SIMULATOR -> GpaSimulatorController.render(
                    this,
                    content,
                    display(),
                    simTargetGpa,
                    simRemainingEcts,
                    { target ->
                        simTargetGpa = target
                        render()
                    },
                    { ects ->
                        simRemainingEcts = ects
                        render()
                    }
                )
                Tabs.CAMPUS_GUIDE -> CampusGuideController.render(this, content)
                Tabs.NEWS -> NewsScreenController.render(
                    this,
                    content,
                    display(),
                    newsQuery,
                    { q -> newsQuery = q },
                    { refreshStudentServices("news") },
                    studentServices().optJSONObject("news") ?: JSONObject()
                )
                Tabs.ATTENDANCE -> AttendanceScreenController.render(
                    this,
                    content,
                    display(),
                    attendanceFilter,
                    { f ->
                        attendanceFilter = f
                        render()
                    },
                    { render() }
                )
            }
        } catch (e: Exception) {
            UiHelper.note(this, content, ApiErrorUi.message(this, e), Tone.ERROR)
        }
        updateBusy(busy)
    }

    private fun renderGrades() {
        val displayed = display()
        if (!grades.semesterInitialized) {
            displayed.optJSONObject("snapshot")?.let { raw ->
                val snapshot = pl.vistula.checker.core.Snapshot.from(raw)
                grades.semester = pl.vistula.checker.core.GradeSemesters.current(snapshot, java.time.LocalDate.now(UsosClient.ZONE))
                    ?: pl.vistula.checker.core.GradeSemesters.ordered(snapshot, java.time.LocalDate.now(UsosClient.ZONE)).firstOrNull().orEmpty()
                grades.semesterInitialized = true
            }
        }
        GradesScreenController.render(
        this,
        content,
        displayed,
        state,
        demo,
        grades.semester,
        grades.type,
        grades.order,
        grades.query,
        grades.filtersExpanded,
        { exp ->
            grades.filtersExpanded = exp
            render()
        },
        { sem ->
            grades.semester = sem
            if (sem.isNotEmpty()) grades.semesterExpansion[sem] = true
            render()
        },
        { gt ->
            grades.type = gt
            render()
        },
        { go ->
            grades.order = go
            studentPrefs.gradeOrder = go
            render()
        },
        { gq -> grades.query = gq },
        {
            grades.resetFilters()
            studentPrefs.gradeOrder = grades.order
            render()
        },
        { sync() },
        object : GradesScreenController.GradesListener {
            override fun onFilterChanged() {
                render()
            }

            override fun onOpenTask(title: String) {
                editTask(null, title)
            }
        }
    )
    }

    private fun ensureCatalogLoaded() {
        if (catalogLoaded || catalogLoading || isDestroyed) return
        catalogLoading = true
        io.execute {
            try {
                val parsed = JSONArray(asset("api/index.json"))
                runOnUiThread {
                    catalog = parsed
                    catalogLoaded = true
                    catalogLoading = false
                    if (!isDestroyed && tab == Tabs.API && api.currentMethod == null) render()
                }
            } catch (e: Exception) {
                Diagnostics.swallowed("MainActivity/catalog", e)
                runOnUiThread { catalogLoading = false }
            }
        }
    }

    private fun renderApiExplorer() {
        val method = api.currentMethod
        val methodJson = api.currentMethodJson
        if (method == null && !catalogLoaded) {
            ensureCatalogLoaded()
            UiHelper.note(this, content, getString(R.string.loading), Tone.MUTED)
            return
        }
        if (method != null && methodJson != null) {
            ApiExplorerController.renderMethodDetails(
                this,
                content,
                scroll,
                methodJson,
                api.favorites,
                uploadBytes,
                {
                    api.closeMethod()
                    render()
                },
                object : ApiExplorerController.ApiCallback {
                    override fun onExecuteRequest(
                        metadata: JSONObject,
                        values: Map<String, String>,
                        method: String,
                        uploadBytes: ByteArray?,
                        onSuccess: Consumer<UsosClient.Response>,
                        onFailure: Consumer<String>
                    ) {
                        executeApiRequest(metadata, values, method, uploadBytes, onSuccess, onFailure)
                    }

                    override fun onSelectUploadFile(currentMethod: String) {
                        api.uploadMethod = currentMethod
                        selectUpload.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE))
                    }

                    override fun onSaveResponse(response: UsosClient.Response) {
                        saveResponseFile(response, "usos-response")
                    }
                }
            )
        } else {
            ApiExplorerController.renderCatalog(
                this,
                content,
                catalog,
                api.query,
                api.limit,
                api.readsOnly,
                { enabled ->
                    api.readsOnly = enabled
                    api.module = ""
                    api.limit = pl.vistula.checker.ui.ApiExplorerState.DEFAULT_LIMIT
                    render()
                },
                api.favoritesOnly,
                api.favorites,
                { q -> api.query = q },
                { lim -> api.limit = lim },
                { fav ->
                    api.favoritesOnly = fav
                    api.limit = pl.vistula.checker.ui.ApiExplorerState.DEFAULT_LIMIT
                    render()
                },
                { showMethod(it) }
            )
        }
    }

    private fun renderAccount() {
        AccountScreenController.render(
            this,
            content,
            display(),
            state,
            demo,
            detectedPin,
            object : AccountScreenController.AccountListener {
                override fun onBeginOAuth(key: String, secret: String, scopes: String) {
                    task(
                        {
                            repository.begin(key, secret, scopes, OAUTH_CALLBACK)
                            repository.read()
                        },
                        { s ->
                            state = s
                            render()
                            browser(
                                "https://usosapps.vistula.edu.pl/services/oauth/authorize?oauth_token=" +
                                    OAuth.encode(s.getString("requestToken"))
                            )
                        }
                    )
                }

                override fun onBeginExternalHostOAuth(proxyUrl: String, proxyToken: String, scopes: String) {
                    task(
                        {
                            repository.beginWithExternalHost(proxyUrl, proxyToken, scopes, OAUTH_CALLBACK)
                            repository.read()
                        },
                        { s ->
                            state = s
                            render()
                            browser(
                                "https://usosapps.vistula.edu.pl/services/oauth/authorize?oauth_token=" +
                                    OAuth.encode(s.getString("requestToken"))
                            )
                        }
                    )
                }

                override fun onConfirmPin(pin: String) = confirmLogin(pin)

                override fun onToggleEnabled(enabled: Boolean) {
                    task(
                        {
                            repository.update { s -> s.put("enabled", enabled) }
                            repository.read()
                        },
                        { s ->
                            state = s
                            if (enabled) SyncWorker.schedule(this@MainActivity, state.optLong("interval", 30L))
                            else SyncWorker.cancel(this@MainActivity)
                            render()
                        }
                    )
                }

                override fun onUpdateInterval(interval: Long) {
                    task(
                        {
                            repository.update { s -> s.put("interval", interval) }
                            repository.read()
                        },
                        { s ->
                            state = s
                            ensureSchedule()
                            render()
                        }
                    )
                }

                override fun onReconnect(key: String, secret: String, scopes: String) {
                    task(
                        {
                            // Request the new token BEFORE modifying local state so offline/rejected scopes keep the account intact.
                            repository.reauthorize(key, secret, scopes, OAUTH_CALLBACK)
                            SyncWorker.cancel(this@MainActivity)
                            ClassReminderReceiver.cancel(this@MainActivity)
                            TodayScheduleWidget.updateAll(this@MainActivity)
                            QuickStatusWidget.updateAll(this@MainActivity)
                            repository.read()
                        },
                        { s ->
                            setLoadedState(s)
                            settingsPage = "settings.connection"
                            render()
                            browser(
                                "https://usosapps.vistula.edu.pl/services/oauth/authorize?oauth_token=" +
                                    OAuth.encode(s.getString("requestToken"))
                            )
                        }
                    )
                }

                override fun onReconnectExternalHost(proxyUrl: String, proxyToken: String, scopes: String) {
                    task(
                        {
                            repository.reauthorizeWithExternalHost(proxyUrl, proxyToken, scopes, OAUTH_CALLBACK)
                            SyncWorker.cancel(this@MainActivity)
                            ClassReminderReceiver.cancel(this@MainActivity)
                            TodayScheduleWidget.updateAll(this@MainActivity)
                            QuickStatusWidget.updateAll(this@MainActivity)
                            repository.read()
                        },
                        { s ->
                            setLoadedState(s)
                            settingsPage = "settings.connection"
                            render()
                            browser(
                                "https://usosapps.vistula.edu.pl/services/oauth/authorize?oauth_token=" +
                                    OAuth.encode(s.getString("requestToken"))
                            )
                        }
                    )
                }

                override fun onDisconnect() = disconnectAccount()

                override fun onStartDemo() {
                    grades.clearSemester()
                    grades.semesterInitialized = false
                    demo = true
                    tab = 0
                    render()
                }

                override fun onEndDemo() {
                    grades.clearSemester()
                    grades.semesterInitialized = false
                    demo = false
                    render()
                }

                override fun onRequestNotifications() {
                    requestNotifications()
                }
            }
        )
    }

    private fun renderSchedule() {
        ScheduleScreenController.render(
            this,
            content,
            display(),
            state,
            demo,
            schedule.date,
            schedule.mode,
            demoPlanDays,
            { dVal ->
                schedule.date = dVal
                render()
            },
            { mVal ->
                schedule.mode = mVal
                studentPrefs.calendarMode = mVal
                render()
            },
            { sync() },
            object : ScheduleScreenController.ScheduleListener {
                override fun onOpenTask(title: String) {
                    editTask(null, title)
                }

                override fun onAbsenceRecorded() {
                    render()
                }
            }
        )
        if (schedule.focusCurrent && content.findViewById<View?>(R.id.schedule_swipe_content) != null) {
            schedule.focusCurrent = false
            val ongoing = content.findViewById<View?>(R.id.schedule_current_lesson)
            if (ongoing != null) {
                OneShotPreDrawListener.add(scroll) {
                    if (tab != Tabs.SCHEDULE || content.findViewById<View?>(R.id.schedule_current_lesson) !== ongoing) return@add
                    val cardPosition = IntArray(2)
                    val viewportPosition = IntArray(2)
                    ongoing.getLocationOnScreen(cardPosition)
                    scroll.getLocationOnScreen(viewportPosition)
                    scroll.scrollTo(
                        0,
                        max(0, scroll.scrollY + cardPosition[1] - viewportPosition[1] - UiHelper.dp(this, 8))
                    )
                }
            }
        }
    }


    @Throws(JSONException::class)
    fun display(): JSONObject = if (demo) Demo.state(demoChanged, demoPlanDays) else state

    fun connected(): Boolean = state.optString("token").isNotEmpty()

    fun isDemo(): Boolean = demo

    fun showWelcome(step: Int = 0) {
        welcomeStep = 0
        getSharedPreferences("welcome", MODE_PRIVATE).edit { putInt("step", welcomeStep) }
        render()
        scroll.scrollTo(0, 0)
    }

    fun finishWelcome(startDemo: Boolean, configure: Boolean) {
        getSharedPreferences("welcome", MODE_PRIVATE).edit { putBoolean("seen", true).remove("step") }
        welcomeStep = -1
        if (startDemo) {
            demo = true
            navigate(Tabs.HOME)
        } else if (configure) {
            demo = false
            tab = 4
            settingsPage = "settings.connection"
            render()
            scroll.scrollTo(0, 0)
        } else {
            navigate(Tabs.HOME)
        }
    }

    fun attendancePreferences(): SharedPreferences =
        getSharedPreferences(if (demo) "attendance_tracker_demo" else "attendance_tracker", MODE_PRIVATE)

    fun setDemo(demo: Boolean) {
        this.demo = demo
        if (demo) welcomeStep = -1
        render()
    }

    fun selectGradeSemester(term: String) {
        grades.select(term)
        if (tab == Tabs.GRADES) render()
    }

    fun getCalendarDate(): String = schedule.date
    fun setCalendarDate(date: String) {
        schedule.date = date
    }

    fun shouldFocusCurrentSchedule(): Boolean = schedule.focusCurrent

    fun setScheduleNavigation(action: IntConsumer?) {
        if (scroll is ScheduleScrollView) {
            (scroll as ScheduleScrollView).setScheduleNavigation(action)
        }
    }

    fun getCalendarMode(): String = schedule.mode
    fun setCalendarMode(mode: String) {
        schedule.mode = mode
    }

    fun getDocumentQuery(): String = documentQuery
    fun getApiModule(): String = api.module
    fun setApiModule(module: String) {
        api.module = module
        api.limit = pl.vistula.checker.ui.ApiExplorerState.DEFAULT_LIMIT
        render()
    }

    fun setDocumentQuery(query: String) {
        documentQuery = query
    }

    fun serviceAccountState(): JSONObject = if (demo) JSONObject().put("campusOverride", demoCampus).put("staffStatus", 2).put("studentStatusCode", 2) else state

    fun currentServiceCampus(): String = CampusAffiliation.selected(repository.read())

    @Throws(Exception::class)
    private fun studentServices(): JSONObject {
        if (demo) return DemoStudentServices.data()
        return state.optJSONObject("studentServices") ?: JSONObject()
    }

    fun refreshStudentServices(vararg sections: String) {
        if (sections.isEmpty()) return
        val section = sections.first()
        if (demo) {
            render()
            return
        }
        val publicNews = section == "news" && CampusAffiliation.canShowPublicNews(state)
        if (!publicNews) {
            if (!connected() || state.optBoolean("authorizationError")) {
                error(getString(if (state.optBoolean("authorizationError")) R.string.account_session_expired else R.string.services_connect_first))
                return
            }
            if (state.optLong("retryAt") > System.currentTimeMillis()) {
                error(getString(R.string.services_retry_at, UiHelper.timestamp(state.optLong("retryAt"))))
                return
            }
            // Mapped scope for optional student and lecturer services
            val scope = StudentServiceLoader.requiredScope(section)
            if (sections.size == 1 && !StudentServiceLoader.isScopeOptional(section) && !StudentServices.hasScope(state.optString("scopes"), scope)) {
                error(getString(R.string.services_scope_required, scope))
                return
            }
        }
        refreshTask(
            {
                val current = repository.read()
                val hasToken = current.optString("token").isNotEmpty()
                val authErr = current.optBoolean("authorizationError")
                val currentScopes = current.optString("scopes")
                if (section in setOf("news", "usosNews") && hasToken && !authErr &&
                    current.optJSONObject("studentServices")?.optJSONObject("affiliation") == null) {
                    StudentServiceLoader.refresh(repository, "affiliation")
                }
                for (sec in sections) {
                    val secScope = StudentServiceLoader.requiredScope(sec)
                    if (StudentServiceLoader.isScopeOptional(sec) || StudentServices.hasScope(currentScopes, secScope)) {
                        try {
                            StudentServiceLoader.refresh(repository, sec)
                        } catch (e: VaultUnreadableException) {
                            throw e
                        } catch (e: Exception) {
                            Diagnostics.swallowed("MainActivity/services", e)
                            if (sections.size == 1) throw e
                        }
                    }
                }
                repository.read()
            },
            { result ->
                setLoadedState(result)
                render()
                if ("payments" in sections) {
                    DeadlineWorker.refresh(applicationContext)
                    val app = applicationContext
                    runInBackground { QuickStatusWidget.updateAll(app) }
                }
                if (section == "affiliation" && tab == Tabs.NEWS && CampusAffiliation.selected(state).isNotEmpty()) refreshStudentServices("news")
            }
        )
    }

    internal fun runInBackground(work: () -> Unit) {
        io.execute {
            try {
                work()
            } catch (e: Exception) {
                Diagnostics.swallowed("MainActivity/bg", e)
            }
        }
    }

    private fun clearAccountLocalPrefs() {
        getSharedPreferences(StudentPrefs.NAME, MODE_PRIVATE).edit {
            remove(pl.vistula.checker.LecturerWriteActions.PREF_AUDIT_LOG)
            remove(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES_ACK)
            remove(pl.vistula.checker.LecturerWriteActions.PREF_EXPERIMENTAL_WRITES)
            remove("taskDeadlines.last")
            remove("paymentDeadlines.last")
            remove("api_catalog_favorites")
        }
        getSharedPreferences("permissions", MODE_PRIVATE).edit { clear() }
        getSharedPreferences("api_catalog", MODE_PRIVATE).edit { clear() }
        val toolLayout = getSharedPreferences("tool_layout", MODE_PRIVATE)
        val keysToRemove = toolLayout.all.keys.filter { it.startsWith("documents.details.") }
        if (keysToRemove.isNotEmpty()) {
            toolLayout.edit { keysToRemove.forEach { remove(it) } }
        }
        pl.vistula.checker.ui.StaffDirectoryController.clearSessionCache()
    }

    private fun resetAccountUiState() {
        mailFilter = ""
        mailQuery = ""
        detectedPin = ""
        api.favorites.clear()
        api.drafts = JSONObject()
        uploadBytes = null
        api.uploadMethod = null
        exportResponse = null
        pendingCalendar = null
        grades.clearSemester()
        grades.semesterInitialized = false
        platon.resetAutoTry()
        pl.vistula.checker.ui.StaffDirectoryController.clearSessionCache()
    }

    fun accountPage(): String? = settingsPage
    fun rememberAccountPage(page: String) { settingsPage = page }

    fun openAccountPage(page: String?) {
        settingsPage = page ?: "overview"
        render()
        scroll.scrollTo(0, 0)
    }

    /** Switches directly to Account with the requested sub-page open in a single render. */
    fun openAccountSection(page: String) {
        welcomeStep = -1
        api.closeMethod()
        tab = Tabs.ACCOUNT
        settingsPage = page
        scroll.scrollTo(0, 0)
        render()
    }

    fun selectCampus(campus: String) {
        if (campus.isNotEmpty() && !CampusAffiliation.campuses.containsKey(campus)) return
        if (demo) { demoCampus = campus.ifEmpty { "0000" }; render(); return }
        val session = repository.editSession(state)
        task({
            repository.update(session) { latest ->
                if (campus.isEmpty()) latest.remove("campusOverride") else latest.put("campusOverride", campus)
                latest.optJSONObject("studentServices")?.remove("news")
            }
            val credentials = repository.read()
            if (credentials.optString("token").isNotEmpty() && !credentials.optBoolean("authorizationError") &&
                credentials.optLong("retryAt") <= System.currentTimeMillis()) StudentServiceLoader.refresh(repository, "affiliation")
            repository.read()
        }, { latest ->
            state = latest
            render()
            if (tab == Tabs.NEWS && CampusAffiliation.selected(state).isNotEmpty()) refreshStudentServices("news")
        })
    }

    /** Actions are single-shot and may only deliver a result to the account that initiated them. */
    fun <T> studentAction(scope: String, operation: (UsosClient, JSONObject) -> T, done: (T) -> Unit) {
        if (!liveService(scope)) return
        task(
            {
                val credentials = serviceCredentials(scope)
                val result = try {
                    val guarded = UsosClient(credentials, {}, { address ->
                        check(Repository.sameAccount(credentials, serviceCredentials(scope))) {
                            getString(R.string.service_action_unavailable)
                        }
                        java.net.URI(address).toURL().openConnection() as java.net.HttpURLConnection
                    })
                    operation(guarded, credentials)
                } catch (failure: Exception) {
                    if (failure is UsosClient.ApiException) {
                        recordApiFailure(credentials, failure)
                    }
                    if (failure is IOException && failure !is UsosClient.ApiException) {
                        throw IllegalStateException(getString(R.string.service_action_uncertain))
                    }
                    if (failure is IllegalStateException) throw IllegalStateException(getString(R.string.service_action_unavailable))
                    throw failure
                }
                check(Repository.sameAccount(credentials, repository.read())) { getString(R.string.service_action_unavailable) }
                result
            },
            { done(it) }
        )
    }

    fun <T> universityRead(operation: (UsosClient) -> T, done: (T) -> Unit) =
        universityRequest(state, operation, {}, done)

    fun <T> mailRequest(account: JSONObject, operation: (UsosClient) -> T,
                        failed: () -> Unit = {}, done: (T) -> Unit) {
        if (demo || busy || tab != Tabs.USOSMAIL || !SharedRepository.sameAccount(account, state) ||
            !StudentServices.hasScope(state.optString("scopes"), "mailclient")) {
            failed()
            Toast.makeText(this, when {
                demo -> R.string.services_demo_action
                busy -> R.string.loading
                else -> R.string.settings_mailclient_access
            }, Toast.LENGTH_LONG).show()
            return
        }
        universityRequest(account, operation, failed, done)
    }

    private fun <T> universityRequest(account: JSONObject, operation: (UsosClient) -> T, failed: () -> Unit, done: (T) -> Unit) {
        if (demo || !connected()) {
            Toast.makeText(this, if (demo) R.string.services_demo_action else R.string.services_connect_first, Toast.LENGTH_LONG).show()
            return
        }
        val originTab = tab
        task({
            val credentials = repository.read()
            check(SharedRepository.sameAccount(account, credentials) && !credentials.optBoolean("authorizationError"))
            check(credentials.optLong("retryAt") <= System.currentTimeMillis()) { getString(R.string.error_rate_limit) }
            val client = UsosClient(credentials, {}, { address ->
                check(SharedRepository.sameAccount(credentials, repository.read()))
                java.net.URI(address).toURL().openConnection() as java.net.HttpURLConnection
            })
            val result = try {
                operation(client)
            } catch (failure: UsosClient.ApiException) {
                recordApiFailure(credentials, failure)
                throw failure
            }
            check(SharedRepository.sameAccount(credentials, repository.read()))
            result
        }, { result -> if (tab == originTab && SharedRepository.sameAccount(account, state)) done(result) }, { failed() })
    }

    fun openApiModule(module: String) {
        api.openModule(module)
        navigate(Tabs.API)
    }

    fun openApiMethod(method: String, parameters: Map<String, String>) {
        try {
            api.drafts.put(method, JSONObject(parameters))
        } catch (e: JSONException) {
            error(ApiErrorUi.message(this, e))
            return
        }
        tab = 3
        showMethod(method)
    }

    fun apiDraft(method: String): JSONObject {
        var draft = api.drafts.optJSONObject(method)
        if (draft == null) {
            draft = JSONObject()
            try {
                api.drafts.put(method, draft)
            } catch (ignored: JSONException) {
            }
        }
        return draft
    }

    fun apiUpload(method: String): ByteArray? = if (method == api.uploadMethod) uploadBytes else null

    private fun liveService(scope: String): Boolean {
        if (demo) {
            Toast.makeText(this, R.string.services_demo_action, Toast.LENGTH_LONG).show()
            return false
        }
        if (!connected()) {
            Toast.makeText(this, R.string.services_connect_first, Toast.LENGTH_LONG).show()
            return false
        }
        if (!StudentServices.hasScope(state.optString("scopes"), scope)) {
            error(getString(R.string.services_scope_required, scope))
            return false
        }
        return true
    }

    @Throws(Exception::class)
    private fun serviceCredentials(scope: String): JSONObject {
        val credentials = repository.read()
        if (credentials.optString("token").isEmpty() || credentials.optBoolean("authorizationError")) {
            throw IllegalStateException(getString(R.string.services_connect_first))
        }
        if (!StudentServices.hasScope(credentials.optString("scopes"), scope)) {
            throw IllegalStateException(getString(R.string.services_scope_required, scope))
        }
        if (credentials.optLong("retryAt") > System.currentTimeMillis()) {
            throw IllegalStateException(getString(R.string.error_rate_limit))
        }
        return credentials
    }

    private fun recordApiFailure(expected: JSONObject, failure: UsosClient.ApiException) {
        repository.update { latest ->
            if (Repository.sameAccount(expected, latest)) {
                if (failure.retryAt > latest.optLong("retryAt")) latest.put("retryAt", failure.retryAt)
                if (failure.authorization) latest.put("authorizationError", true).put("enabled", false)
            }
        }
    }

    fun performLecturerWrite(isPoints: Boolean, nodeId: String, studentId: String, value: String, comment: String) {
        if (!liveService("crstests") || !liveService("staff_perspective")) return
        val prefs = getSharedPreferences("student_tools", MODE_PRIVATE)
        val kvStore = object : KeyValueStore {
            override fun getString(key: String, defaultValue: String): String = prefs.getString(key, defaultValue) ?: defaultValue
            override fun putString(key: String, value: String) { prefs.edit { putString(key, value) } }
            override fun getBoolean(key: String, defaultValue: Boolean): Boolean = prefs.getBoolean(key, defaultValue)
            override fun putBoolean(key: String, value: Boolean) { prefs.edit { putBoolean(key, value) } }
            override fun getLong(key: String, defaultValue: Long): Long = prefs.getLong(key, defaultValue)
            override fun putLong(key: String, value: Long) { prefs.edit { putLong(key, value) } }
            override fun clear() { prefs.edit { clear() } }
        }
        task(
            {
                val credentials = serviceCredentials("crstests")
                check(pl.vistula.checker.core.StudentServices.hasScope(credentials.optString("scopes"), "staff_perspective")) {
                    getString(R.string.service_action_unavailable)
                }
                val client = UsosClient(credentials)
                val sameAccount = {
                    check(SharedRepository.sameAccount(credentials, repository.read())) {
                        getString(R.string.service_action_unavailable)
                    }
                }
                try {
                    if (isPoints) {
                        LecturerWriteActions.updatePoints(client, credentials, nodeId, studentId, value.replace(',', '.').toDoubleOrNull() ?: throw IllegalArgumentException("Invalid points"), comment, null, kvStore, sameAccount)
                    } else {
                        LecturerWriteActions.updateGrade(client, credentials, nodeId, studentId, value.toIntOrNull() ?: throw IllegalArgumentException("Invalid grade order"), comment, "", null, kvStore, sameAccount)
                    }
                } catch (failure: UsosClient.ApiException) {
                    recordApiFailure(credentials, failure)
                    throw failure
                } catch (failure: LecturerWriteActions.Uncertain) {
                    (failure.cause as? UsosClient.ApiException)?.let { recordApiFailure(credentials, it) }
                    throw failure
                }
                try {
                    StudentServiceLoader.refresh(repository, "lecturerTests")
                    repository.read()
                } catch (e: Exception) {
                    throw LecturerWriteActions.ConfirmedRefreshFailed(e)
                }
            },
            { result ->
                state = result
                render()
                Toast.makeText(this, R.string.lecturer_write_success, Toast.LENGTH_LONG).show()
            }
        )
    }

    fun mobileCardAction(order: Boolean, id: String) {
        if (!liveService("cards")) return
        MaterialAlertDialogBuilder(this)
            .setTitle(if (order) R.string.cards_order else R.string.cards_revoke)
            .setMessage(if (order) getString(R.string.cards_order_confirm) else getString(R.string.cards_revoke_confirm, id))
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(if (order) R.string.cards_order else R.string.cards_revoke) { _, _ ->
                task(
                    {
                        val credentials = serviceCredentials("cards")
                        val client = UsosClient(credentials)
                        try {
                            pl.vistula.checker.MobileCardActions.perform(client, credentials, order, id) {
                                check(SharedRepository.sameAccount(credentials, repository.read())) {
                                    getString(R.string.service_action_unavailable)
                                }
                            }
                        } catch (failure: UsosClient.ApiException) {
                            recordApiFailure(credentials, failure)
                            throw failure
                        } catch (uncertain: MobileCardActions.Uncertain) {
                            (uncertain.cause as? UsosClient.ApiException)?.let { recordApiFailure(credentials, it) }
                            throw uncertain
                        }
                        try {
                            StudentServiceLoader.refresh(repository, "cards")
                            repository.read()
                        } catch (e: Exception) {
                            throw MobileCardActions.ConfirmedRefreshFailed(e)
                        }
                    },
                    { result ->
                        state = result
                        render()
                        Toast.makeText(this, R.string.cards_action_success, Toast.LENGTH_LONG).show()
                    }
                )
            }
            .show()
    }

    fun showMobileActivation(id: String) {
        if (!liveService("cards")) return
        task({
            val credentials = serviceCredentials("cards")
            val data = try {
                MobileCardActions.activation(UsosClient(credentials), id)
            } catch (failure: UsosClient.ApiException) {
                recordApiFailure(credentials, failure)
                throw failure
            }
            check(SharedRepository.sameAccount(credentials, repository.read())) {
                getString(R.string.service_action_unavailable)
            }
            data
        }, { data ->
            if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return@task
            mobileActivationDialog?.dismiss()
            val activationToken = StudentServices.text(data, "token")
            val distributionPass = StudentServices.text(data, "distribution_pass")
            val dialog = MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cards_activation_title)
                .setMessage(getString(R.string.cards_activation_data, activationToken, distributionPass))
                .setNeutralButton(R.string.btn_copy) { _, _ ->
                    UiHelper.copyToClipboard(this, getString(R.string.cards_activation_title), "$activationToken\n$distributionPass")
                }
                .setPositiveButton(R.string.btn_close, null).create()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.setOnDismissListener {
                dialog.findViewById<TextView>(android.R.id.message)?.text = ""
                mobileActivationDialog = null
            }
            mobileActivationDialog = dialog
            dialog.show()
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        })
    }

    fun downloadStudentDocument(endpoint: String, argument: String, id: String, name: String) {
        if (!liveService("adm_documents")) return
        if (!setOf("services/blobbox/get", "services/adm_documents/get_upo", "services/adm_documents/get_upd").contains(endpoint)) return
        task(
            {
                val credentials = serviceCredentials("adm_documents")
                val response = try {
                    UsosClient(credentials).requestData(
                        "GET",
                        endpoint,
                        mapOf(argument to id),
                        true,
                        credentials.optString("token"),
                        credentials.optString("tokenSecret"),
                        null,
                        null
                    )
                } catch (failure: UsosClient.ApiException) {
                    recordApiFailure(credentials, failure)
                    throw failure
                }
                check(SharedRepository.sameAccount(credentials, repository.read())) {
                    getString(R.string.service_action_unavailable)
                }
                response
            },
            { response -> saveResponseFile(response, name) }
        )
    }

    private fun saveResponseFile(response: UsosClient.Response, name: String) {
        exportResponse = response
        val extension = when {
            response.mime.contains("json") -> ".json"
            response.mime.contains("pdf") -> ".pdf"
            response.mime.contains("xml") -> ".xml"
            response.mime.contains("calendar") -> ".ics"
            response.binary() -> ".bin"
            else -> ".txt"
        }
        var filename = name.replace(UNSAFE_FILE_CHARS, "_")
        if (filename.length > 100) filename = filename.substring(0, 100)
        if (filename.trim().isEmpty()) filename = "usos-document"
        try {
            createExport.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .setType(response.mime)
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_TITLE, filename + extension)
            )
        } catch (e: ActivityNotFoundException) {
            exportResponse = null
            error(getString(R.string.toast_export_calendar_error))
        }
    }

    fun getCalendarQuery(): String = schedule.query
    fun setCalendarQuery(query: String) {
        schedule.query = query
    }

    fun saveCalendar(ics: String) {
        pendingCalendar = ics
        try {
            createCalendar.launch(
                Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .setType("text/calendar")
                    .addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_TITLE, "plan_zajec_vistula.ics")
            )
        } catch (e: ActivityNotFoundException) {
            pendingCalendar = null
            Toast.makeText(this, R.string.toast_export_calendar_error, Toast.LENGTH_SHORT).show()
        }
    }

    fun personalTasks(): JSONArray = tasksFlow.personalTasks()

    private val demoNoticeState = JSONObject()
    var mailFilter = ""
    var mailQuery = ""
    fun openFailedMail() {
        mailFilter = "error"
        mailQuery = ""
        navigate(Tabs.USOSMAIL)
    }

    fun noticeState(services: JSONObject): JSONObject = if (demo) {
        demoNoticeState.put("studentServices", services)
    } else state

    fun markNotices(ids: Set<String>, read: Boolean) {
        if (demo) {
            pl.vistula.checker.core.UsosNotices.mark(demoNoticeState, ids, read)
            render()
            return
        }
        val session = repository.editSession(state)
        task({
            repository.update(session) { pl.vistula.checker.core.UsosNotices.mark(it, ids, read) }
            repository.read()
        }, { latest -> state = latest; render() })
    }

    fun openTasks(selectedFilter: String) {
        tasks.open(selectedFilter)
        navigate(Tabs.TASKS)
    }

    fun editTask(existing: JSONObject?, suggestedTitle: String?) = tasksFlow.edit(existing, suggestedTitle)

    fun savePersonalTask(entry: JSONObject) = tasksFlow.save(entry)

    fun mutateTasks(id: String, remove: Boolean) = tasksFlow.mutate(id, remove)

    fun openPlatonMessages() = platon.openMessages()

    fun connectPlaton() = platon.connect()

    fun lessonDetails(lesson: LessonTime) {
        ScheduleScreenController.showLessonDetails(
            this,
            lesson,
            object : ScheduleScreenController.ScheduleListener {
                override fun onOpenTask(title: String) {
                    editTask(null, title)
                }

                override fun onAbsenceRecorded() {
                    render()
                }
            }
        )
    }

    fun refreshGrades() {
        if (demo || !connected()) return
        refreshTask(
            {
                repository.refreshGrades { message ->
                    runOnUiThread {
                        if (!isDestroyed) progress.text = pl.vistula.checker.core.SyncProgress.localized(message, Language.currentLocale(this).language)
                    }
                }
                repository.read()
            },
            { latest ->
                setLoadedState(latest)
                render()
                val app = applicationContext
                runInBackground { QuickStatusWidget.updateAll(app) }
                Toast.makeText(this, R.string.grades_updated, Toast.LENGTH_SHORT).show()
            }
        )
    }

    fun sync() {
        if (demo) {
            demoChanged = true
            tab = 1
            render()
            val app = applicationContext
            runInBackground {
                TodayScheduleWidget.updateAll(app)
                QuickStatusWidget.updateAll(app)
            }
        } else {
            val position = scroll.scrollY
            val first = state.optJSONObject("snapshot") == null
            refreshTask(
                {
                    val changes = repository.syncAndNotify(true) { message ->
                        runOnUiThread {
                            if (!isDestroyed) progress.text = pl.vistula.checker.core.SyncProgress.localized(message, Language.currentLocale(this).language)
                        }
                    }
                    val latest = repository.read()
                    val lastAffiliation = latest.optJSONObject("studentServices")?.optJSONObject("affiliation")?.optLong("attemptAt") ?: 0L
                    if (System.currentTimeMillis() - lastAffiliation > 24 * 60 * 60_000L) {
                        try { StudentServiceLoader.refresh(repository, "affiliation") } catch (e: Exception) { Diagnostics.swallowed("MainActivity", e) /* Optional campus data must not discard a valid grade sync. */ }
                    }
                    ClassReminderReceiver.scheduleNext(this)
                    TodayScheduleWidget.updateAll(this)
                    QuickStatusWidget.updateAll(this)
                    SyncResult(repository.read(), changes.size, first)
                },
                { result ->
                    setLoadedState(result.state)
                    DeadlineWorker.refresh(applicationContext)
                    render()
                    scroll.post { scroll.scrollTo(0, position) }
                    val message = when {
                        result.first -> getString(R.string.first_sync_saved)
                        result.changes == 0 -> getString(R.string.sync_result_up_to_date)
                        else -> getString(R.string.sync_result_changes, result.changes)
                    }
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                    platon.afterUsosRefresh()
                }
            )
        }
    }

    private fun showMethod(name: String) {
        task(
            { JSONObject(asset("api/" + name.replace("/", "__") + ".json")) },
            { json ->
                api.currentMethod = name
                api.currentMethodJson = json
                render()
            }
        )
    }

    private fun executeApiRequest(
        metadata: JSONObject,
        values: Map<String, String>,
        method: String,
        upload: ByteArray?,
        onSuccess: Consumer<UsosClient.Response>,
        onFailure: Consumer<String>
    ) {
        task(
            {
                val expected = repository.read()
                val wasDemo = demo
                var credentials = JSONObject(expected.toString())
                if (demo) credentials = JSONObject()
                check(demo || expected.optLong("retryAt") <= System.currentTimeMillis()) { getString(R.string.error_rate_limit) }
                if (credentials.optString("key").isEmpty() && !BuildConfig.USOS_KEY.isNullOrEmpty()) {
                    credentials.put("key", BuildConfig.USOS_KEY.trim())
                    credentials.put("secret", BuildConfig.USOS_SECRET.trim())
                }
                val response = try {
                    UsosClient(credentials).explore(metadata, values, method, upload, "upload.bin")
                } catch (failure: UsosClient.ApiException) {
                    if (!wasDemo) recordApiFailure(expected, failure)
                    throw failure
                }
                val latest = repository.read()
                check(demo == wasDemo && SharedRepository.sameSession(expected, latest)) {
                    getString(R.string.service_action_unavailable)
                }
                response
            },
            { if (tab == Tabs.API && api.currentMethod == metadata.optString("name")) onSuccess.accept(it) },
            onFailure
        )
    }

    private fun ensureSchedule() {
        if (state.optBoolean("enabled") && connected()) {
            SyncWorker.schedule(this, state.optLong("interval", 30))
        }
    }

    /** Change stamp and language of the state last read by [load]; equal values mean there is nothing new to read. */
    private var loadedKey: String? = null

    private fun currentStampKey(): String? = repository.stamp()
        .takeIf { it != pl.vistula.checker.StateCache.NO_STAMP }
        ?.let { "$it/${Language.currentLocale(this).language}" }

    private fun setLoadedState(newState: JSONObject, key: String? = currentStampKey()) {
        state = newState
        loadedKey = key
    }

    private fun load() {
        if (loadingState || busy || refreshing.get() || isDestroyed) return
        loadingState = true
        val prevState = state
        io.execute {
            try {
                val key = currentStampKey()
                val unchanged = key != null && key == loadedKey
                val latest = if (unchanged) null else repository.read()
                val changed = latest != null && (key != null || prevState.toString() != latest.toString())
                runOnUiThread {
                    loadingState = false
                    if (isDestroyed || busy || refreshing.get()) return@runOnUiThread
                    val clockChanged = (tab == Tabs.HOME || tab == Tabs.SCHEDULE) && renderedMinute != System.currentTimeMillis() / 60000
                    if (latest != null) setLoadedState(latest, key)
                    if (changed || clockChanged) {
                        val position = scroll.scrollY
                        render()
                        scroll.post { scroll.scrollTo(0, position) }
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { loadingState = false }
            }
        }
    }

    /** Non-blocking refresh task: keeps navigation, scrolling, and Back responsive while network sync runs. */
    private fun <T> refreshTask(job: Job<T>, done: Done<T>) {
        if (isDestroyed) return
        if (busy || !refreshing.compareAndSet(false, true)) {
            Toast.makeText(this, R.string.loading, Toast.LENGTH_SHORT).show()
            return
        }
        val expectedSession = state.optString("accountSession")
        refreshingUi = true
        updateRefreshIndicator(true)
        io.execute {
            try {
                val result = job.run()
                val latestSession = try { repository.read().optString("accountSession") } catch (_: Exception) { expectedSession }
                runOnUiThread {
                    refreshing.set(false)
                    refreshingUi = false
                    if (isDestroyed) return@runOnUiThread
                    updateRefreshIndicator(busy)
                    if (expectedSession.isNotEmpty() && latestSession != expectedSession) return@runOnUiThread
                    try {
                        done.accept(result)
                    } catch (e: Exception) {
                        error(ApiErrorUi.message(this, e))
                    }
                }
            } catch (e: Exception) {
                val latest: JSONObject = try { repository.read() } catch (_: Exception) { state }
                runOnUiThread {
                    refreshing.set(false)
                    refreshingUi = false
                    if (isDestroyed) return@runOnUiThread
                    setLoadedState(latest)
                    updateRefreshIndicator(busy)
                    if (tab == Tabs.HOME || tab == Tabs.HISTORY || tab == Tabs.GRADES || tab == Tabs.SCHEDULE || tab == Tabs.TASKS) render()
                    if (Repository.cause(e) is VaultUnreadableException) offerVaultReset() else error(ApiErrorUi.message(this, e))
                }
            }
        }
    }

    private fun updateRefreshIndicator(visible: Boolean) {
        if (visible) progress.setText(R.string.loading)
        progress.visibility = if (visible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.progress_indicator)?.visibility = if (visible) View.VISIBLE else View.GONE
        swipeRefresh?.isRefreshing = visible
    }

    private fun interface Job<T> {
        @Throws(Exception::class)
        fun run(): T
    }

    private fun interface Done<T> {
        @Throws(Exception::class)
        fun accept(value: T)
    }

    private fun <T> task(job: Job<T>, done: Done<T>) {
        task(job, done, Consumer {})
    }

    private fun <T> task(job: Job<T>, done: Done<T>, failed: Consumer<String>) {
        if (isDestroyed) return
        if (busy) {
            Toast.makeText(this, R.string.loading, Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        updateBusy(true)
        io.execute {
            try {
                val result = job.run()
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    busy = false
                    updateBusy(false)
                    try {
                        done.accept(result)
                    } catch (e: Exception) {
                        error(ApiErrorUi.message(this, e))
                    }
                    handleOAuthCallback(intent)
                }
            } catch (e: Exception) {
                val latest: JSONObject = try {
                    repository.read()
                } catch (ignored: Exception) {
                    state
                }
                val recovered = latest
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    busy = false
                    state = recovered
                    updateBusy(false)
                    if (tab == Tabs.HOME || tab == Tabs.HISTORY || tab == Tabs.GRADES || tab == Tabs.SCHEDULE || tab == Tabs.TASKS) render()
                    failed.accept(ApiErrorUi.message(this, e))
                    if (Repository.cause(e) is VaultUnreadableException) offerVaultReset() else error(ApiErrorUi.message(this, e))
                    handleOAuthCallback(intent)
                }
            }
        }
    }

    /** Removes the account and everything stored for it on this phone, then shows the signed-out app. */
    private fun disconnectAccount() {
        task(
            {
                SyncWorker.cancel(this)
                repository.disconnect()
                PlatonRunner.forget(this)
                clearAccountLocalPrefs()
                ClassReminderReceiver.cancel(this)
                androidx.core.app.NotificationManagerCompat.from(this).cancelAll()
                TodayScheduleWidget.updateAll(this)
                QuickStatusWidget.updateAll(this)
                repository.read()
            },
            { s ->
                setLoadedState(s)
                stateLoaded = true
                resetAccountUiState()
                demo = false
                render()
            }
        )
    }

    /**
     * The encrypted store cannot be decrypted (lost Keystore key or a damaged file), so no action can succeed until it
     * is cleared. Clearing is the same as disconnecting and happens only after the student confirms.
     */
    private fun offerVaultReset() {
        if (vaultResetOffered || isFinishing) return
        vaultResetOffered = true
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.vault_unreadable_title)
            .setMessage(R.string.vault_unreadable_message)
            .setNegativeButton(R.string.btn_cancel, null)
            .setPositiveButton(R.string.vault_reset_btn) { _, _ -> disconnectAccount() }
            .setOnDismissListener { vaultResetOffered = false }
            .show()
    }

    private fun updateBusy(value: Boolean) {
        setButtons(root, !value)
        navigation?.let { nav ->
            for (i in 0 until nav.menu.size) {
                nav.menu[i].isEnabled = !value
            }
        }
        updateRefreshIndicator(value || refreshingUi)
    }

    private fun setButtons(v: View, enabled: Boolean) {
        if (v is Button || v is CompoundButton || v is Spinner || v is EditText || v.isClickable) {
            if (!enabled) {
                if (v.getTag(R.id.tag_busy_prev_enabled) !is Boolean) v.setTag(R.id.tag_busy_prev_enabled, v.isEnabled)
                v.isEnabled = false
            } else {
                val prev = v.getTag(R.id.tag_busy_prev_enabled)
                if (prev is Boolean) {
                    v.isEnabled = prev
                    v.setTag(R.id.tag_busy_prev_enabled, null)
                }
            }
        }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                setButtons(v.getChildAt(i), enabled)
            }
        }
    }

    private fun checkClipboardForPin() {
        try {
            val cb = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager
            if (cb != null && cb.hasPrimaryClip() && cb.primaryClip != null && cb.primaryClip!!.itemCount > 0) {
                val item = cb.primaryClip!!.getItemAt(0)
                if (item != null && item.text != null) {
                    val clip = item.text.toString().trim().replace(WHITESPACE, "")
                    if (clip.matches(PIN_SHAPE) && clip != detectedPin) {
                        detectedPin = clip
                        Toast.makeText(this, R.string.pin_detected_clipboard, Toast.LENGTH_LONG).show()
                        render()
                    }
                }
            }
        } catch (e: Exception) {
            pl.vistula.checker.Diagnostics.swallowed("MainActivity", e)
        }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        } else {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
    }

    fun browser(address: String) {
        UiHelper.browser(this, address)
    }

    private fun error(message: String) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.error_dialog_title)
            .setMessage(message)
            .setPositiveButton(R.string.btn_ok, null)
            .setNeutralButton(R.string.error_dialog_copy) { _, _ ->
                val clipboard = getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(UiHelper.privateClip(getString(R.string.error_clipboard_label), message))
            }
            .show()
    }

    @Throws(IOException::class)
    private fun asset(path: String): String {
        assets.open(path).use { input ->
            ByteArrayOutputStream().use { bytes ->
                val buffer = ByteArray(8192)
                var count: Int
                while (input.read(buffer).also { count = it } != -1) {
                    bytes.write(buffer, 0, count)
                }
                return bytes.toString("UTF-8")
            }
        }
    }

    private fun onDocumentResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == 23 && resultCode != RESULT_OK) pendingCalendar = null
        if (requestCode == 22 && resultCode != RESULT_OK) exportResponse = null
        val uri = data?.data
        if (resultCode == -1 && uri != null) {
            if ((requestCode == 21 || requestCode == 22 || requestCode == 23 || requestCode == 24 || requestCode == 25) &&
                ("content" != uri.scheme || uri.authority.isNullOrEmpty() ||
                    uri.authority == packageName || uri.authority?.startsWith("$packageName.") == true)
            ) {
                if (requestCode == 22) exportResponse = null
                if (requestCode == 23) pendingCalendar = null
                error(getString(R.string.error_invalid_document_uri))
                return
            }
            if (requestCode == 21 && api.currentMethod != null && api.currentMethod == api.uploadMethod) {
                task(
                    {
                        contentResolver.openInputStream(uri).use { input ->
                            ByteArrayOutputStream().use { bytes ->
                                if (input == null) throw IOException(getString(R.string.error_cant_open_file))
                                val buffer = ByteArray(8192)
                                var count: Int
                                while (input.read(buffer).also { count = it } != -1) {
                                    if (bytes.size() + count > 8388608) {
                                        throw IllegalArgumentException(getString(R.string.error_file_too_large))
                                    }
                                    bytes.write(buffer, 0, count)
                                }
                                bytes.toByteArray()
                            }
                        }
                    },
                    { bytesx ->
                        uploadBytes = bytesx
                        render()
                        Toast.makeText(this, getString(R.string.selected_upload, bytesx.size), Toast.LENGTH_SHORT).show()
                    }
                )
            } else if (requestCode == 23 && pendingCalendar != null) {
                val bytes = pendingCalendar!!.toByteArray(StandardCharsets.UTF_8)
                pendingCalendar = null
                task(
                    {
                        contentResolver.openOutputStream(uri, "wt").use { output ->
                            if (output == null) throw IOException(getString(R.string.error_cant_open_file))
                            output.write(bytes)
                        }
                        true
                    },
                    { Toast.makeText(this, R.string.schedule_calendar_saved, Toast.LENGTH_SHORT).show() }
                )
            } else if (requestCode == 22 && exportResponse != null) {
                val bytes = exportResponse!!.bytes
                exportResponse = null
                task(
                    {
                        contentResolver.openOutputStream(uri, "wt").use { output ->
                            if (output == null) throw IOException()
                            output.write(bytes)
                        }
                        true
                    },
                    { Toast.makeText(this, R.string.toast_api_response_saved, Toast.LENGTH_SHORT).show() }
                )
            } else if (requestCode == 24) {
                val tasksCopy = state.optJSONArray("tasks")?.let { JSONArray(it.toString()) }
                val attendanceRaw = attendancePreferences().getString("data", "{}") ?: "{}"
                val favoritesCopy = HashSet(api.favorites)
                task(
                    {
                        val attendanceObj = runCatching { JSONObject(attendanceRaw) }.getOrDefault(JSONObject())
                        val json = pl.vistula.checker.core.StudyDataBackup.exportJson(tasksCopy, attendanceObj, favoritesCopy)
                        contentResolver.openOutputStream(uri, "wt").use { output ->
                            if (output == null) throw IOException()
                            output.write(json.toByteArray(Charsets.UTF_8))
                        }
                        true
                    },
                    { Toast.makeText(this, R.string.backup_export_done, Toast.LENGTH_SHORT).show() }
                )
            } else if (requestCode == 25) {
                val session = repository.editSession(state)
                task(
                    {
                        val rawBytes = contentResolver.openInputStream(uri).use { input ->
                            ByteArrayOutputStream().use { bytes ->
                                if (input == null) throw IOException(getString(R.string.error_cant_open_file))
                                val buffer = ByteArray(8192)
                                var count: Int
                                while (input.read(buffer).also { count = it } != -1) {
                                    if (bytes.size() + count > pl.vistula.checker.core.StudyDataBackup.MAX_BACKUP_BYTES) {
                                        throw IllegalArgumentException(getString(R.string.error_file_too_large))
                                    }
                                    bytes.write(buffer, 0, count)
                                }
                                bytes.toByteArray()
                            }
                        }
                        val payload = pl.vistula.checker.core.StudyDataBackup.parseImport(String(rawBytes, Charsets.UTF_8))
                        repository.update(session) { s -> s.put("tasks", payload.tasks) }
                        val latest = repository.read()
                        val snapshot = latest.optJSONObject("snapshot")?.let { runCatching { pl.vistula.checker.core.Snapshot.from(it) }.getOrNull() }
                        val reconciled = pl.vistula.checker.core.AttendanceTracker.reconcile(payload.attendance, snapshot)
                        attendancePreferences().edit { putString("data", reconciled.toString()) }
                        getSharedPreferences("api_catalog", MODE_PRIVATE).edit {
                            putStringSet("favorites", HashSet(payload.apiFavorites))
                        }
                        latest to payload.apiFavorites
                    },
                    { (latest, favs) ->
                        setLoadedState(latest)
                        api.favorites.clear()
                        api.favorites.addAll(favs)
                        render()
                        Toast.makeText(this, R.string.backup_import_done, Toast.LENGTH_SHORT).show()
                    },
                    Consumer { Toast.makeText(this, R.string.backup_import_failed, Toast.LENGTH_LONG).show() }
                )
            }
        }
    }

    fun startStudyBackupExport() {
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "vistula-study-backup.json")
        }
        try {
            createStudyBackup.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.toast_export_calendar_error, Toast.LENGTH_LONG).show()
        }
    }

    fun startStudyBackupImport() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
        }
        try {
            openStudyBackup.launch(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.toast_export_calendar_error, Toast.LENGTH_LONG).show()
        }
    }

    private class SyncResult(
        val state: JSONObject,
        val changes: Int,
        val first: Boolean
    )

    companion object {
        private val REFRESHABLE_TABS = setOf(Tabs.HOME, Tabs.SCHEDULE, Tabs.GRADES, Tabs.HISTORY, Tabs.TASKS)
        private val UNSAFE_FILE_CHARS = Regex("[^\\p{L}\\p{N}._ -]")
        private val WHITESPACE = Regex("\\s+")
        private val PIN_SHAPE = Regex("^[a-zA-Z0-9]{6,16}$")
        private const val OAUTH_SCHEME = "usoschecker"
        private const val OAUTH_HOST = "oauth"
        private const val OAUTH_CALLBACK = "$OAUTH_SCHEME://$OAUTH_HOST"
        private fun historyFilter(intent: Intent): String {
            val kind = intent.getStringExtra("historyKind")
            return if ("ocena" == kind || "plan" == kind) kind else pl.vistula.checker.ui.HistoryUiState.ALL
        }
    }
}

