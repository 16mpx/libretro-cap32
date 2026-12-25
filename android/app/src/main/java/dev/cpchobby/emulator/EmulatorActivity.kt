package dev.cpchobby.emulator

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.input.InputManager
import android.os.Bundle
import android.os.Environment
import android.os.Process
import android.provider.MediaStore
import android.provider.Settings
import android.text.TextUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

/** Shows one running machine. Lives in its own process, which ends when the machine is closed. */
class EmulatorActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var screen: AspectLayout
    /** The title and the icons, in one line or, on a narrow screen, two. */
    private lateinit var bar: LinearLayout
    private lateinit var icons: LinearLayout
    private lateinit var corner: LinearLayout
    private lateinit var leaveFullscreen: ImageButton
    private lateinit var column: LinearLayout
    private lateinit var keyboard: KeyboardView
    private var keyboardLanguage = CpcKeys.Language.ENGLISH
    private lateinit var joystick: JoystickView
    private lateinit var overlays: FrameLayout
    private lateinit var drawer: MenuDrawer
    private lateinit var diskButton: ImageButton
    private var title: TextView? = null
    private lateinit var speedButton: ImageButton
    private val swapButtons = ArrayList<ImageButton>()

    private lateinit var machine: Machine
    private lateinit var states: States
    private lateinit var content: Content
    private lateinit var filters: Filters
    private lateinit var cheats: CheatPages
    private val settings by lazy { getSharedPreferences("app", MODE_PRIVATE) }

    /** The game that was started, if any. */
    private var game: File? = null
    /** Disks or tapes to swap between, and the one in the drive. */
    private val images = ArrayList<File>()
    private var inserted: File? = null
        set(value) { field = value; showTitle() }

    private var overlay: Overlay? = null
    private var inFront = false
    private var fullscreen = false
    private var lightOn = false
    private var fast = false
    private var keyboardShown = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        machine = Machine.valueOf(intent.getStringExtra(MACHINE) ?: Machine.CPC6128.name)
        images += intent.getStringArrayExtra(IMAGES).orEmpty().map { File(it) }
        game = images.getOrNull(intent.getIntExtra(START, 0))
        inserted = game
        if (game?.let { swappable(it) } == false) images.clear()
        val system = File(filesDir, "system").apply { mkdirs() }
        // The core names what a game saves after the disk's file only, so every game gets its own folder
        val saves = File(filesDir, "saves/${images.firstOrNull()?.parentFile?.name ?: "basic"}").apply { mkdirs() }
        states = States(filesDir, machine, game)
        content = Content(this)
        filters = Filters(this)
        filters.apply()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        buildViews()
        cheats = CheatPages(this, drawer, ::toast) { game?.let { Files.stem(it.name) } }

        if (!Host.isRunning()) {
            Option.prepare(this, machine, saved = !intent.getBooleanExtra(SAFE, false))
            val content = intent.getStringExtra(PLAYLIST) ?: game?.path
            if (!Host.start("libretro.so", system.path, saves.path, content)) finish()
        }
        getSystemService(InputManager::class.java).registerInputDeviceListener(controllers, null)
        if (intent.getBooleanExtra(PROBLEM, false)) toast(getString(
            if (intent.getBooleanExtra(SAFE, false)) R.string.started_safely else R.string.game_stopped))
        screen.post(object : Runnable {
            override fun run() {
                if (isDestroyed) return
                if (!Host.isRunning() && !isFinishing) return finish()
                Host.takeMessage()?.let { toast(it) }
                screen.aspect = Host.aspect()
                if (Host.driveLight() != lightOn) {
                    lightOn = !lightOn
                    diskButton.setImageDrawable(Ui.icon(this@EmulatorActivity, R.drawable.ic_disk,
                        if (lightOn) Ui.ACTIVE else Ui.TEXT))
                    keyboard.light = lightOn
                }
                if (Host.isFastForward() != fast) showSpeed()  // the core speeds up tapes by itself
                if (Host.takeKeyboardWish()) showKeyboard(!keyboardShown)
                screen.postDelayed(this, 200)
            }
        })
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // The screen

    private fun buildViews() {
        val surface = SurfaceView(this)
        surface.holder.addCallback(this)
        screen = AspectLayout(this).apply { addView(surface) }
        joystick = JoystickView(this)
        drawer = MenuDrawer(this).apply { onChanged = { updatePause() } }
        overlays = FrameLayout(this)

        title = TextView(this).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            textSize = 14f
            setTextColor(Ui.MUTED)
        }
        showTitle()
        icons = LinearLayout(this).apply {
            addIcon(R.drawable.ic_folder, R.string.open_file) { openGame() }
            diskButton = addIcon(R.drawable.ic_disk, R.string.disks) { drawer.show(getString(R.string.disks), disksPage) }
            swapButtons += addIcon(R.drawable.ic_swap, R.string.next_disk) { nextDisk() }
            addIcon(R.drawable.ic_bookmark, R.string.states) { drawer.show(getString(R.string.states), statesPage) }
            addIcon(R.drawable.ic_chip, R.string.machine) { drawer.show(getString(R.string.machine), machinePage) }
            addIcon(R.drawable.ic_joystick, R.string.joystick) { show(JOYSTICK, !shown(JOYSTICK)) }
            addIcon(R.drawable.ic_keyboard, R.string.keyboard) { showKeyboard(!keyboardShown) }
            speedButton = addIcon(R.drawable.ic_fast_forward, R.string.fast_forward) { toggleSpeed() }
            addIcon(R.drawable.ic_fullscreen, R.string.fullscreen) { setFullscreen(true) }
            addIcon(R.drawable.ic_menu, R.string.menu) { drawer.show("", rootPage) }
        }
        bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title)
            addView(icons)
        }
        corner = LinearLayout(this).apply {
            background = GradientDrawable().apply { setColor(Ui.SCRIM); cornerRadius = dp(22).toFloat() }
            swapButtons += addIcon(R.drawable.ic_swap, R.string.next_disk) { nextDisk() }
            addIcon(R.drawable.ic_keyboard, R.string.keyboard) { showKeyboard(!keyboardShown) }
            leaveFullscreen = addIcon(R.drawable.ic_fullscreen_exit, R.string.leave_fullscreen) { setFullscreen(false) }
            addIcon(R.drawable.ic_menu, R.string.menu) { drawer.show("", rootPage) }
        }
        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar)
            addView(FrameLayout(context).apply {
                addView(screen)
                addView(joystick)
                addView(corner, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END)
                    .apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(column)
            addView(overlays)
            addView(drawer)
            setOnApplyWindowInsetsListener { v, insets ->
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(i.left, i.top, i.right, i.bottom)
                insets
            }
        })
        createKeyboard()

        // Only available once the content view is set
        window.insetsController?.apply {
            systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsets.Type.systemBars())
        }
    }

    /** The machine, and the program or the disk in the drive. */
    private fun showTitle() {
        val file = game?.takeUnless { swappable(it) } ?: inserted
        title?.text = listOfNotNull(machine.title, file?.name).joinToString(" · ")
    }

    private fun LinearLayout.addIcon(icon: Int, name: Int, action: () -> Unit): ImageButton {
        val button = Ui.iconButton(context, icon, getString(name), action = action)
        button.isFocusable = false
        addView(button, LinearLayout.LayoutParams(button.dp(46), button.dp(44)))
        return button
    }

    private fun shown(part: String) = settings.getBoolean(part, true)

    private fun show(part: String, value: Boolean) {
        settings.edit().putBoolean(part, value).apply()
        arrange()
    }

    private fun showKeyboard(value: Boolean) {
        keyboardShown = value
        arrange()
    }

    private val keyboardLook get() =
        KeyboardLook.entries.find { it.name == settings.getString(KEYBOARD_LOOK, null) } ?: KeyboardLook.MATCH

    /** The keyboard goes below the picture, in the chosen look and with the legends of the machine's language. */
    private fun createKeyboard() {
        if (::keyboard.isInitialized) {
            keyboard.releaseAll()
            column.removeView(keyboard)
        }
        keyboardLanguage = Option.language(this, machine)
        keyboard = keyboardLook.create(this, machine, keyboardLanguage)
        keyboard.light = lightOn
        column.addView(keyboard, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        arrange()
    }

    private fun showSpeed() {
        fast = Host.isFastForward()
        speedButton.setImageDrawable(Ui.icon(this, R.drawable.ic_fast_forward, if (fast) Ui.ACTIVE else Ui.TEXT))
    }

    private fun setFullscreen(value: Boolean) {
        fullscreen = value
        arrange()
    }

    /** Shows and hides the parts of the screen according to the current choices. */
    private fun arrange() {
        fun View.showIf(value: Boolean) { visibility = if (value) View.VISIBLE else View.GONE }
        joystick.release()
        keyboard.releaseAll()
        // On a low screen with the keyboard, the picture needs the room of the icon bar
        val low = keyboardShown && resources.configuration.screenHeightDp < 600
        bar.showIf(!fullscreen && !low)
        val narrow = resources.configuration.screenWidthDp < 600
        bar.orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        title?.run {
            setPadding(dp(16), if (narrow) dp(8) else 0, dp(16), 0)
            layoutParams = if (narrow) LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                else LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        }
        icons.layoutParams = LinearLayout.LayoutParams(if (narrow) MATCH_PARENT else WRAP_CONTENT, WRAP_CONTENT)
        for (i in 0 until icons.childCount) icons.getChildAt(i).run {
            layoutParams = if (narrow) LinearLayout.LayoutParams(0, dp(44), 1f) else LinearLayout.LayoutParams(dp(46), dp(44))
        }
        corner.showIf(fullscreen || low)
        leaveFullscreen.showIf(fullscreen)
        keyboard.showIf(keyboardShown)
        joystick.showIf(shown(JOYSTICK) && !keyboardShown)  // what is left of the screen is too small for both
        screen.atTop = settings.getBoolean(PICTURE_TOP, false) &&
            resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        swapButtons.forEach { it.showIf(images.size > 1) }
        showSpeed()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        arrange()
    }

    // Screens over the machine

    private fun open(view: View) {
        overlays.removeAllViews()
        overlays.addView(view, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        overlay = view as Overlay
        updatePause()
    }

    private fun closeOverlay() {
        currentFocus?.let {
            getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                .hideSoftInputFromWindow(it.windowToken, 0)
        }
        overlays.removeAllViews()
        overlay = null
        if (Option.language(this, machine) != keyboardLanguage) createKeyboard()
        updatePause()
    }

    private val menuOpen get() = overlay != null || drawer.isOpen

    private fun updatePause() {
        if (menuOpen) {
            keyboard.releaseAll()
            joystick.release()
        }
        Host.setPaused(!inFront || menuOpen)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            drawer.back() -> Unit
            overlay != null -> if (overlay?.back() == false) closeOverlay()
            fullscreen -> setFullscreen(false)
            else -> drawer.show("", rootPage)
        }
    }

    // Menu pages

    private val rootPage: Page = {
        item(getString(R.string.open_file) + "…", R.drawable.ic_folder) { openGame() }
        if (recents().isNotEmpty()) submenu(getString(R.string.open_recent), R.drawable.ic_history, page = recentPage)
        submenu(getString(R.string.disks) + "…", R.drawable.ic_disk, inserted?.takeIf { swappable(it) }?.name, disksPage)
        submenu(getString(R.string.machine) + "…", R.drawable.ic_chip, "${machine.title}, ${machine.detail}", machinePage)
        submenu(getString(R.string.states) + "…", R.drawable.ic_bookmark, page = statesPage)
        submenu(getString(R.string.pokes) + "…", R.drawable.ic_poke, page = cheats.page)
        submenu(getString(R.string.reset) + "…", R.drawable.ic_reset, page = resetPage)
        item(getString(R.string.save_picture), R.drawable.ic_camera) { savePicture() }
        rule()
        submenu(getString(R.string.controls) + "…", R.drawable.ic_controls, page = controlsPage)
        item(getString(R.string.settings) + "…", R.drawable.ic_settings) { openSettings() }
        item(getString(R.string.about), R.drawable.ic_info) { about() }
        rule()
        item(getString(R.string.quit), R.drawable.ic_quit) { setResult(QUIT); finish() }
    }

    private val recentPage: Page = {
        for (pick in recents()) item(pick.name, R.drawable.ic_file, pick.entry?.let { pick.file.name }) { start(pick) }
    }

    private val disksPage: Page = {
        for (image in images) choice(Files.stem(image.name), image == inserted) { insert(image) }
        if (images.isEmpty()) note(getString(R.string.no_disks))
        else rule()
        if (images.size > 1) item(getString(R.string.next_disk), R.drawable.ic_swap) { nextDisk() }
        item(getString(R.string.insert_other), R.drawable.ic_folder) {
            browse(R.string.insert_other, { Files.isFloppy(it) || Files.isTape(it) }) { pick ->
                working({ content.prepare(pick) }) { set ->
                    set.images.forEach { if (it !in images) images += it }
                    closeOverlay()
                    insert(set.images[set.start])
                }
            }
        }
        if (inserted?.let { swappable(it) } == true) item(getString(R.string.eject), R.drawable.ic_eject) {
            if (Host.eject()) { inserted = null; toast(getString(R.string.ejected)) }
        }
    }

    private val machinePage: Page = {
        for (m in Machine.entries) choice(m.title, m == machine, m.detail) {
            if (m != machine) relaunch(Intent().putExtra(MACHINE, m.name))
        }
    }

    private val statesPage: Page = {
        item(getString(R.string.save_state), R.drawable.ic_save) { save(false) }
        item(getString(R.string.load_state) + "…", R.drawable.ic_load) {
            open(StatesScreen(this@EmulatorActivity, states, ::closeOverlay) { state ->
                closeOverlay()
                cheats.release()
                loaded(Host.loadState(state.path))
            })
        }
        rule()
        item(getString(R.string.quick_save), R.drawable.ic_save) { save(true) }
        if (states.hasQuick) item(getString(R.string.quick_load), R.drawable.ic_load) {
            cheats.release()
            loaded(states.loadQuick())
        }
    }

    private val resetPage: Page = {
        if (game != null) item(getString(R.string.restart_game), R.drawable.ic_reset, getString(R.string.restart_detail)) {
            relaunch(Intent().putExtras(intent).apply { removeExtra(PROBLEM); removeExtra(SAFE) })
        }
        item(getString(R.string.reset_basic), R.drawable.ic_reset, getString(R.string.reset_basic_detail)) {
            cheats.release()
            Host.resetToBasic()
        }
    }

    private val controlsPage: Page = {
        toggle(getString(if (shown(JOYSTICK)) R.string.hide_joystick else R.string.show_joystick), R.drawable.ic_joystick) {
            show(JOYSTICK, !shown(JOYSTICK))
        }
        item(getString(if (keyboardShown) R.string.hide_keyboard else R.string.show_keyboard), R.drawable.ic_keyboard) {
            showKeyboard(!keyboardShown)
        }
        submenu(getString(R.string.joystick_style), R.drawable.ic_controls, page = stylePage)
        item(getString(R.string.move_joystick) + "…", R.drawable.ic_joystick) { moveJoystick() }
        submenu(getString(R.string.keyboard_look), R.drawable.ic_keyboard, page = lookPage)
    }

    private val stylePage: Page = {
        for (style in JoystickView.Style.entries) choice(styleName(style), style == joystick.style) {
            joystick.style = style
            refreshSettings()
        }
    }

    private val lookPage: Page = {
        for (look in KeyboardLook.entries) choice(getString(look.title), look == keyboardLook, getString(look.detail)) {
            settings.edit().putString(KEYBOARD_LOOK, look.name).apply()
            createKeyboard()
            refreshSettings()
        }
    }

    private fun styleName(style: JoystickView.Style) = resources.getStringArray(R.array.joystick_styles)[style.ordinal]

    private fun moveJoystick() {
        if (keyboardShown) showKeyboard(false)
        show(JOYSTICK, true)
        open(JoystickMover(this, joystick, ::closeOverlay))
    }

    private val filterPage: Page = {
        for (filter in filters.all()) choice(filter.title, filter.id == filters.current, filter.detail, stay = true,
            remove = if (!filter.added) null else ({ filters.remove(filter.id); drawer.refresh() })) {
            if (!filters.choose(filter.id)) toast(getString(R.string.filter_failed))
        }
        rule()
        item(getString(R.string.add_filter), R.drawable.ic_folder) {
            browse(R.string.add_filter, { it.endsWith(".glsl", true) }) { pick ->
                working({ filters.add(pick.name, content.bytes(pick, 1 shl 20)) }) { id ->
                    closeOverlay()
                    if (!filters.choose(id)) {
                        filters.remove(id)
                        toast(getString(R.string.filter_failed))
                    }
                    showFilters()
                }
            }
        }
        note(getString(R.string.filter_note))
    }

    /** The machine stays in view beside the list, to compare the filters. */
    private fun showFilters() {
        closeOverlay()
        drawer.show(getString(R.string.filter), filterPage, dim = false)
    }

    private val positionPage: Page = {
        val atTop = settings.getBoolean(PICTURE_TOP, false)
        for (top in listOf(false, true)) choice(positionName(top), top == atTop) {
            show(PICTURE_TOP, top)
            refreshSettings()
        }
    }

    private fun positionName(top: Boolean) = getString(if (top) R.string.position_top else R.string.position_middle)

    private fun refreshSettings() {
        screen.postDelayed({ (overlay as? SettingsScreen)?.refresh() }, 150)
    }

    private fun openSettings() {
        val extras = listOf(
            ExtraSetting(null, SettingsScreen.Tab.DISPLAY, getString(R.string.filter), { filters.title() }) { showFilters() },
            ExtraSetting(null, SettingsScreen.Tab.DISPLAY, getString(R.string.position), {
                positionName(settings.getBoolean(PICTURE_TOP, false))
            }) { drawer.show(getString(R.string.position), positionPage) },
            ExtraSetting(null, SettingsScreen.Tab.CONTROLS, getString(R.string.controllers), {
                Pad.connected().joinToString().ifEmpty { getString(R.string.no_controllers) }
            }) { runCatching { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) } },
            ExtraSetting(null, SettingsScreen.Tab.CONTROLS, getString(R.string.joystick_style), { styleName(joystick.style) }) {
                drawer.show(getString(R.string.joystick_style), stylePage)
            },
            ExtraSetting(null, SettingsScreen.Tab.CONTROLS, getString(R.string.move_joystick), {
                getString(R.string.move_detail)
            }) { moveJoystick() },
            ExtraSetting(null, SettingsScreen.Tab.CONTROLS, getString(R.string.keyboard_look), {
                getString(keyboardLook.title)
            }) { drawer.show(getString(R.string.keyboard_look), lookPage) },
        )
        open(SettingsScreen(this, machine, extras, ::closeOverlay))
    }

    // Games and disks

    private fun swappable(file: File) = Files.isFloppy(file.name) || Files.isTape(file.name)

    private fun browse(title: Int, accepts: (String) -> Boolean, onPick: (Pick) -> Unit) =
        browse(getString(title), accepts, false, onPick)

    private fun browse(title: String, accepts: (String) -> Boolean, withRecents: Boolean, onPick: (Pick) -> Unit) =
        open(FileBrowser(this, title, accepts, if (withRecents) recents() else emptyList(), content, onPick, ::closeOverlay))

    private fun openGame() = browse(getString(R.string.open_file), Files::isGame, true) { start(it) }

    /** Runs slow file work off the main thread, then goes on with its result. */
    private fun <T> working(work: () -> T, then: (T) -> Unit) = Thread {
        val result = runCatching(work)
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            result.onSuccess(then).onFailure {
                android.util.Log.w("emulator", it)
                toast(getString(R.string.cannot_open))
            }
        }
    }.start()

    private fun start(pick: Pick) = working({ content.prepare(pick) }) { game ->
        val list = (listOf(pick) + recents()).distinct().take(12)
        settings.edit().putString(RECENTS, list.joinToString("\n") { it.save() }).commit()
        val next = Intent().putExtra(START, game.start).putExtra(IMAGES, game.images.map { it.path }.toTypedArray())
            .putExtra(PLAYLIST, game.playlist?.path)
        // Cartridges only fit the Plus. After one, MainActivity goes back to the machine used before
        val borrowed = intent.getBooleanExtra(BORROWED, false)
        if (Files.isCartridge(pick.name) && (machine != Machine.PLUS || borrowed))
            next.putExtra(MACHINE, Machine.PLUS.name).putExtra(BORROWED, true)
        else if (!borrowed) next.putExtra(MACHINE, machine.name)
        relaunch(next)
    }

    private fun recents() = settings.getString(RECENTS, null).orEmpty().lines().filter { it.isNotEmpty() }.map { Pick.load(it) }

    /** Ends this machine; MainActivity starts the next one. */
    private fun relaunch(next: Intent) {
        setResult(RESULT_OK, next)
        finish()
    }

    private fun insert(image: File) {
        if (Host.insertImage(image.path)) {
            inserted = image
            toast(getString(R.string.inserted, Files.stem(image.name)))
        } else toast(getString(R.string.cannot_open))
        arrange()
    }

    private fun nextDisk() {
        if (images.isNotEmpty()) insert(images[(images.indexOf(inserted) + 1) % images.size])
    }

    private fun save(quick: Boolean) = toast(getString(if (states.save(quick)) R.string.state_saved else R.string.state_failed))

    private fun loaded(ok: Boolean) {
        if (!ok) return toast(getString(R.string.state_failed))
        // A state remembers which disk was in the drive
        Host.insertedImage()?.let { path -> images.find { it.path == path }?.let { inserted = it } }
    }

    private fun toggleSpeed() {
        Host.setFastForward(!Host.isFastForward())
        arrange()
    }

    private fun savePicture() {
        val picture = States.screenshot() ?: return
        working({
            val name = "${game?.let { Files.stem(it.name) } ?: machine.title} ${System.currentTimeMillis()}.png"
            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/CPCHobby")
            }) ?: throw java.io.IOException("no media store")
            // Twice the size: phones and tablets smooth small pictures into a blur
            val large = Bitmap.createScaledBitmap(picture, picture.width * 2, picture.height * 2, false)
            contentResolver.openOutputStream(uri)!!.use { large.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }) { toast(getString(R.string.picture_saved)) }
    }

    private fun about() {
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        AlertDialog.Builder(this).setTitle("${getString(R.string.app_name)} $version")
            .setMessage(R.string.about_text).setPositiveButton(R.string.close, null).show()
    }

    // Life cycle and input

    override fun onResume() {
        super.onResume()
        inFront = true
        (overlay as? FileBrowser)?.refresh()
        refreshSettings()  // a controller may have been paired
        updatePause()
    }

    override fun onPause() {
        inFront = false
        keyboard.releaseAll()
        joystick.release()
        updatePause()
        Host.saveDisk()  // Android may end the app from here on
        super.onPause()
    }

    override fun onDestroy() {
        super.onDestroy()
        getSystemService(InputManager::class.java).unregisterInputDeviceListener(controllers)
        if (isFinishing) {
            Host.stop()
            Process.killProcess(Process.myPid())
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) = Host.setSurface(holder.surface)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Host.redraw()
    override fun surfaceDestroyed(holder: SurfaceHolder) = Host.setSurface(null)

    private val controllers = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) {
            val device = InputDevice.getDevice(id)
            if (Pad.isController(device)) toast(getString(R.string.controller_connected, device!!.name))
            refreshSettings()
        }
        override fun onInputDeviceRemoved(id: Int) {
            Pad.forget(id)
            refreshSettings()
        }
        override fun onInputDeviceChanged(id: Int) = Unit
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (menuOpen) {
            // A gamepad moves through the menus: its A button chooses and B goes back
            val key = when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_DPAD_CENTER
                KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BACK
                else -> event.keyCode
            }
            return super.dispatchKeyEvent(if (key == event.keyCode) event else KeyEvent(event.action, key))
        }
        if (Pad.onKey(event)) return true
        val code = Keys.fromAndroid(event.keyCode)
        if (code == 0) return super.dispatchKeyEvent(event)
        if (event.repeatCount == 0) Host.key(code, event.action == KeyEvent.ACTION_DOWN)
        return true
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent) =
        (!menuOpen && Pad.onMotion(event)) || super.dispatchGenericMotionEvent(event)

    companion object {
        const val MACHINE = "machine"
        const val IMAGES = "images"
        const val START = "start"
        const val PLAYLIST = "playlist"
        const val BORROWED = "borrowed"
        const val PROBLEM = "problem"
        const val SAFE = "safe"
        const val QUIT = RESULT_FIRST_USER
        private const val PICTURE_TOP = "picture_top"
        private const val RECENTS = "recents"
        private const val JOYSTICK = "show_joystick"
        private const val KEYBOARD_LOOK = "keyboard_look"
    }
}
