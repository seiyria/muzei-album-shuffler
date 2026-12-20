package app.albumshuffle

import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlin.concurrent.thread

/**
 * Also serves as Muzei's setup screen, which must return RESULT_OK to activate the source.
 * In that case it closes itself as soon as there is an album.
 */
class SettingsActivity : ComponentActivity() {
    private lateinit var store: PhotoStore
    private lateinit var linkField: EditText
    private lateinit var status: TextView
    private lateinit var syncButton: Button
    private lateinit var shuffleButton: Button

    /** WorkManager also reports the previous sync, whose error is old news. */
    private var watchingSync = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        val root = findViewById<View>(R.id.root)
        val padding = root.paddingLeft
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.setPadding(padding + bars.left, padding + bars.top, padding + bars.right, padding + bars.bottom)
            insets
        }

        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES && Build.VERSION.SDK_INT >= 29 // Older themes are always light
        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }

        store = PhotoStore.get(this)
        linkField = findViewById(R.id.link)
        status = findViewById(R.id.status)
        syncButton = findViewById(R.id.sync)
        shuffleButton = findViewById(R.id.shuffle)

        if (savedInstanceState == null) linkField.setText(store.link)
        syncButton.setOnClickListener { sync() }
        shuffleButton.setOnClickListener {
            shuffleButton.isEnabled = false
            thread {
                AlbumFeed(applicationContext).reshuffle()
                runOnUiThread { showCached(getString(R.string.shuffled)) }
            }
        }
        findViewById<Spinner>(R.id.interval).apply {
            adapter = ArrayAdapter.createFromResource(
                context, R.array.intervals, android.R.layout.simple_spinner_dropdown_item
            )
            setSelection(ShuffleWorker.INTERVALS.indexOf(store.intervalMinutes).coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>, view: View?, position: Int, id: Long) {
                    val minutes = ShuffleWorker.INTERVALS[position]
                    if (minutes == store.intervalMinutes) return // Also called for the initial selection
                    store.intervalMinutes = minutes
                    reschedule()
                }

                override fun onNothingSelected(parent: AdapterView<*>) = Unit
            }
        }
        findViewById<Switch>(R.id.wifi_only).apply {
            isChecked = store.wifiOnly
            setOnCheckedChangeListener { _, checked ->
                store.wifiOnly = checked
                reschedule()
            }
        }
        val muzei = packageManager.getLaunchIntentForPackage("net.nurik.roman.muzei")
        findViewById<Button>(R.id.muzei).apply {
            setOnClickListener { startActivity(muzei) }
            // Pointless when Muzei opened this screen.
            visibility = if (muzei == null || callingActivity != null) View.GONE else View.VISIBLE
        }

        showCached()
        finishSetup()
        // Queues a photo for Muzei's next button if nothing is, e.g. after an update.
        if (store.link != null) thread { AlbumFeed(applicationContext).ensureArtwork() }
        WorkManager.getInstance(this).getWorkInfosForUniqueWorkLiveData(SyncWorker.SYNC_NOW)
            .observe(this) { it.firstOrNull()?.let(::showSync) }
    }

    private fun reschedule() {
        if (store.link != null) SyncWorker.ensureScheduled(this, update = true)
    }

    private fun sync() {
        val link = AlbumFetcher.findLink(linkField.text.toString())
        if (link == null) {
            linkField.error = getString(R.string.bad_link)
            linkField.requestFocus() // The message only shows on the focused field
            return
        }
        linkField.error = null
        linkField.setText(link)
        watchingSync = true
        SyncWorker.syncNow(this, link)
    }

    private fun showSync(info: WorkInfo) {
        if (!info.state.isFinished) {
            watchingSync = true
            syncButton.isEnabled = false
            shuffleButton.isEnabled = false
            status.setText(R.string.syncing)
        } else if (watchingSync) {
            val error = info.outputData.getString(SyncWorker.ERROR)
            showCached(error)
            if (error == null) finishSetup()
        }
    }

    private fun finishSetup() {
        // Muzei opens setup and settings with identical intents, apart from the component.
        val isSetup = intent.component?.className == "app.albumshuffle.SetupActivity"
        if (isSetup && store.photoIds().isNotEmpty()) finish()
    }

    private fun showCached(message: String? = null) {
        val count = store.photoIds().size
        syncButton.isEnabled = true
        shuffleButton.isEnabled = count > 0
        val summary = if (count == 0) getString(R.string.no_album) else resources.getQuantityString(
            R.plurals.album_status, count, store.title, count, store.seenAt().size,
            DateUtils.getRelativeTimeSpanString(store.lastSync)
        )
        status.text = listOfNotNull(message, summary).joinToString("\n\n")
        if (count > 0) setResult(RESULT_OK)
    }
}
