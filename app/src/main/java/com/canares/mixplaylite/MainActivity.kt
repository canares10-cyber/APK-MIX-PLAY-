package com.canares.mixplaylite

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.Color
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.Button
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import kotlin.random.Random

class MainActivity : AppCompatActivity() {

    private var playerA: MediaPlayer? = null
    private var playerB: MediaPlayer? = null

    private val padItems = mutableListOf<Pair<String, String>>() // (name, uri)
    private val activePadPlayers = mutableMapOf<Int, MediaPlayer>()

    private var lockA = false
    private var lockB = false
    private var fullLabelA = false
    private var fullLabelB = true
    private var volA = 1.0f
    private var volB = 1.0f
    private var crossfader = 0.5f

    private var spinA: ObjectAnimator? = null
    private var spinB: ObjectAnimator? = null

    private lateinit var armA: ImageView
    private lateinit var armB: ImageView
    private lateinit var vuA: ProgressBar
    private lateinit var vuB: ProgressBar
    private lateinit var padsContainer: GridLayout

    private val handler = Handler(Looper.getMainLooper())
    private var pendingTarget = ""

    private val pickAudioLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {}

        when (pendingTarget) {
            "A" -> loadDeckA(uri)
            "B" -> loadDeckB(uri)
        }
    }

    private val pickFolderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { treeUri: Uri? ->
        if (treeUri == null) return@registerForActivityResult
        try {
            contentResolver.takePersistableUriPermission(treeUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: Exception) {}
        loadJinglesFromFolder(treeUri)
    }

    private val uiUpdater = object : Runnable {
        override fun run() {
            updateDeckVisuals("A", playerA, armA, vuA)
            updateDeckVisuals("B", playerB, armB, vuB)
            handler.postDelayed(this, 120)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val vinylA = findViewById<ImageView>(R.id.vinylA)
        val vinylB = findViewById<ImageView>(R.id.vinylB)
        armA = findViewById(R.id.armA)
        armB = findViewById(R.id.armB)
        vuA = findViewById(R.id.vuA)
        vuB = findViewById(R.id.vuB)
        padsContainer = findViewById(R.id.padsContainer)

        spinA = createSpinAnimator(vinylA)
        spinB = createSpinAnimator(vinylB)

        findViewById<Button>(R.id.btnLabelModeA).setOnClickListener {
            fullLabelA = !fullLabelA
            vinylA.setImageResource(if (fullLabelA) R.drawable.vinyl_disc_green_full else R.drawable.vinyl_disc_green_center)
            (it as Button).text = if (fullLabelA) "SELO: FULL" else "SELO: CENTRO"
        }

        findViewById<Button>(R.id.btnLabelModeB).setOnClickListener {
            fullLabelB = !fullLabelB
            vinylB.setImageResource(if (fullLabelB) R.drawable.vinyl_disc_red_full else R.drawable.vinyl_disc_red_center)
            (it as Button).text = if (fullLabelB) "SELO: FULL" else "SELO: CENTRO"
        }

        findViewById<Button>(R.id.btnLoadA).setOnClickListener {
            if (lockA && playerA?.isPlaying == true) {
                Toast.makeText(this, "Deck A travado enquanto toca!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            pendingTarget = "A"
            pickAudioLauncher.launch(arrayOf("audio/*"))
        }

        findViewById<Button>(R.id.btnLoadB).setOnClickListener {
            if (lockB && playerB?.isPlaying == true) {
                Toast.makeText(this, "Deck B travado enquanto toca!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            pendingTarget = "B"
            pickAudioLauncher.launch(arrayOf("audio/*"))
        }

        findViewById<Button>(R.id.btnAddFolder).setOnClickListener {
            pickFolderLauncher.launch(null)
        }

        findViewById<Button>(R.id.btnStopAllPads).setOnClickListener {
            stopAllPads()
        }

        findViewById<Button>(R.id.btnPlayA).setOnClickListener { toggleDeck("A") }
        findViewById<Button>(R.id.btnPlayB).setOnClickListener { toggleDeck("B") }
        findViewById<Button>(R.id.btnStopA).setOnClickListener { stopDeck("A") }
        findViewById<Button>(R.id.btnStopB).setOnClickListener { stopDeck("B") }
        findViewById<Button>(R.id.btnBrakeA).setOnClickListener { triggerBrake("A") }
        findViewById<Button>(R.id.btnBrakeB).setOnClickListener { triggerBrake("B") }
        findViewById<Button>(R.id.btnEchoA).setOnClickListener { triggerEchoFade("A") }
        findViewById<Button>(R.id.btnEchoB).setOnClickListener { triggerEchoFade("B") }

        findViewById<Button>(R.id.btnLockA).setOnClickListener {
            lockA = !lockA
            (it as Button).text = if (lockA) "🔒" else "🔓"
        }
        findViewById<Button>(R.id.btnLockB).setOnClickListener {
            lockB = !lockB
            (it as Button).text = if (lockB) "🔒" else "🔓"
        }

        findViewById<SeekBar>(R.id.seekVolA).setOnSeekBarChangeListener(simpleSeek { p ->
            volA = p / 100f
            applyMixVolumes()
        })
        findViewById<SeekBar>(R.id.seekVolB).setOnSeekBarChangeListener(simpleSeek { p ->
            volB = p / 100f
            applyMixVolumes()
        })
        findViewById<SeekBar>(R.id.seekCrossfader).setOnSeekBarChangeListener(simpleSeek { p ->
            crossfader = p / 100f
            applyMixVolumes()
        })

        renderDefaultPadsInfo()
        handler.post(uiUpdater)
    }

    private fun renderDefaultPadsInfo() {
        padsContainer.removeAllViews()
        val colors = listOf("#00C853", "#FFD600", "#FF1744", "#00E676")
        for (i in 0 until 8) {
            val btn = Button(this).apply {
                text = "VINHETA ${i + 1}"
                textSize = 10f
                setTextColor(if (colors[i % 4] == "#FF1744") Color.WHITE else Color.BLACK)
                setBackgroundColor(Color.parseColor(colors[i % 4]))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = 105
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(4, 4, 4, 4)
                }
                setOnClickListener {
                    Toast.makeText(this@MainActivity, "Toque em '+ ABRIR PASTA / VINHETAS' acima para carregar suas vinhetas!", Toast.LENGTH_SHORT).show()
                }
            }
            padsContainer.addView(btn)
        }
    }

    private fun loadJinglesFromFolder(treeUri: Uri) {
        val docDir = DocumentFile.fromTreeUri(this, treeUri) ?: return
        var added = 0
        for (file in docDir.listFiles()) {
            val name = file.name ?: continue
            val isAudio = file.type?.startsWith("audio/") == true ||
                name.endsWith(".mp3", true) || name.endsWith(".wav", true) || name.endsWith(".ogg", true)
            if (isAudio && file.isFile) {
                padItems.add(Pair(name.substringBeforeLast("."), file.uri.toString()))
                added++
            }
        }
        if (added > 0) {
            rebuildPadsGrid()
            Toast.makeText(this, "$added vinheta(s) carregada(s)! Total: ${padItems.size}", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Nenhum áudio encontrado nessa pasta.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun rebuildPadsGrid() {
        padsContainer.removeAllViews()
        val colors = listOf("#00C853", "#FFD600", "#FF1744", "#00E676", "#FFAB00", "#D50000")
        padItems.forEachIndexed { idx, (label, uriStr) ->
            val hex = colors[idx % colors.size]
            val btn = Button(this).apply {
                text = label
                textSize = 10f
                maxLines = 2
                setTextColor(if (hex == "#FF1744" || hex == "#D50000") Color.WHITE else Color.BLACK)
                setBackgroundColor(Color.parseColor(hex))
                layoutParams = GridLayout.LayoutParams().apply {
                    width = 0
                    height = 110
                    columnSpec = GridLayout.spec(GridLayout.UNDEFINED, 1f)
                    setMargins(4, 4, 4, 4)
                }
                setOnClickListener { togglePad(idx, uriStr) }
            }
            padsContainer.addView(btn)
        }
    }

    private fun togglePad(idx: Int, uriStr: String) {
        activePadPlayers[idx]?.let {
            if (it.isPlaying) {
                it.stop()
                it.release()
                activePadPlayers.remove(idx)
                return
            }
            it.release()
        }
        val mp = MediaPlayer.create(this, Uri.parse(uriStr))
        mp?.apply {
            setOnCompletionListener {
                activePadPlayers.remove(idx)
                release()
            }
            start()
            activePadPlayers[idx] = this
        }
    }

    private fun stopAllPads() {
        activePadPlayers.values.forEach {
            try {
                if (it.isPlaying) it.stop()
                it.release()
            } catch (_: Exception) {}
        }
        activePadPlayers.clear()
    }

    private fun updateDeckVisuals(deck: String, player: MediaPlayer?, arm: ImageView, vu: ProgressBar) {
        if (player != null && player.isPlaying && player.duration > 0) {
            val pct = (player.currentPosition.toFloat() / player.duration.toFloat()).coerceIn(0f, 1f)
            // Tonearm rotates from 8° (outer groove) to 28° (inner end groove)
            arm.rotation = 8f + (pct * 20f)
            // Reactive VU animation
            val baseVol = if (deck == "A") volA else volB
            vu.progress = (Random.nextInt(35, 95) * baseVol).toInt().coerceIn(0, 100)
        } else {
            vu.progress = (vu.progress - 12).coerceAtLeast(0)
            if (player == null || player.currentPosition == 0) {
                arm.rotation = 8f
            }
        }
    }

    private fun createSpinAnimator(view: ImageView): ObjectAnimator {
        return ObjectAnimator.ofFloat(view, "rotation", 0f, 360f).apply {
            duration = 2800
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
        }
    }

    private fun loadDeckA(uri: Uri) {
        playerA?.release()
        playerA = MediaPlayer.create(this, uri)?.apply {
            setOnCompletionListener {
                spinA?.pause()
                armA.rotation = 28f
            }
        }
        findViewById<TextView>(R.id.txtTrackA).text = uri.lastPathSegment ?: "Faixa A carregada"
        applyMixVolumes()
    }

    private fun loadDeckB(uri: Uri) {
        playerB?.release()
        playerB = MediaPlayer.create(this, uri)?.apply {
            setOnCompletionListener {
                spinB?.pause()
                armB.rotation = 28f
            }
        }
        findViewById<TextView>(R.id.txtTrackB).text = uri.lastPathSegment ?: "Faixa B carregada"
        applyMixVolumes()
    }

    private fun toggleDeck(deck: String) {
        val player = if (deck == "A") playerA else playerB
        val spin = if (deck == "A") spinA else spinB
        if (player == null) {
            Toast.makeText(this, "Carregue uma música no Deck $deck primeiro.", Toast.LENGTH_SHORT).show()
            return
        }
        if (player.isPlaying) {
            player.pause()
            spin?.pause()
        } else {
            resetSpeed(player)
            applyMixVolumes()
            player.start()
            if (spin?.isStarted == true) spin.resume() else spin?.start()
        }
    }

    private fun stopDeck(deck: String) {
        val player = if (deck == "A") playerA else playerB
        val spin = if (deck == "A") spinA else spinB
        player?.let {
            if (it.isPlaying) it.pause()
            it.seekTo(0)
            resetSpeed(it)
        }
        spin?.pause()
    }

    private fun triggerBrake(deck: String) {
        val player = (if (deck == "A") playerA else playerB) ?: return
        if (!player.isPlaying) return
        val steps = 12
        for (i in 1..steps) {
            handler.postDelayed({
                if (player.isPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    val speed = (1.0f - (i.toFloat() / steps) * 0.85f).coerceAtLeast(0.15f)
                    try {
                        player.playbackParams = PlaybackParams().setSpeed(speed)
                    } catch (_: Exception) {}
                }
                if (i == steps) stopDeck(deck)
            }, (i * 110).toLong())
        }
    }

    private fun triggerEchoFade(deck: String) {
        val player = (if (deck == "A") playerA else playerB) ?: return
        if (!player.isPlaying) return
        val steps = 10
        val baseVol = if (deck == "A") volA else volB
        for (i in 1..steps) {
            handler.postDelayed({
                val factor = (1.0f - i.toFloat() / steps)
                val pulse = if (i % 2 == 0) factor * 0.65f else factor
                val v = (baseVol * pulse).coerceIn(0f, 1f)
                player.setVolume(v, v)
                if (i == steps) {
                    stopDeck(deck)
                    applyMixVolumes()
                }
            }, (i * 150).toLong())
        }
    }

    private fun resetSpeed(player: MediaPlayer) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                player.playbackParams = PlaybackParams().setSpeed(1.0f)
            } catch (_: Exception) {}
        }
    }

    private fun applyMixVolumes() {
        val gA = (volA * (1f - (crossfader - 0.5f).coerceAtLeast(0f) * 2f)).coerceIn(0f, 1f)
        val gB = (volB * (1f - (0.5f - crossfader).coerceAtLeast(0f) * 2f)).coerceIn(0f, 1f)
        playerA?.setVolume(gA, gA)
        playerB?.setVolume(gB, gB)
    }

    private fun simpleSeek(onChange: (Int) -> Unit) = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            onChange(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(uiUpdater)
        playerA?.release()
        playerB?.release()
        stopAllPads()
    }
}
