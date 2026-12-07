package com.example.asrvalidation

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import java.io.IOException

class MainActivity : Activity() {
    private lateinit var statusText: TextView
    private lateinit var resultText: TextView
    private lateinit var debugText: TextView
    private lateinit var startButton: Button
    private lateinit var clearButton: Button

    private var engine: AsrEngine? = null
    private var recorder: AudioRecorder? = null
    private var recording = false
    private var chunkCount = 0
    private var totalInferenceMs = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)
        resultText = findViewById(R.id.resultText)
        debugText = findViewById(R.id.debugText)
        startButton = findViewById(R.id.startButton)
        clearButton = findViewById(R.id.clearButton)

        startButton.setOnClickListener { toggleRecording() }
        clearButton.setOnClickListener { clearText() }

        if (hasRecordPermission()) {
            loadModel()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_RECORD) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                loadModel()
            } else {
                statusText.text = getString(R.string.permission_required)
            }
        }
    }

    override fun onDestroy() {
        stopRecorder()
        super.onDestroy()
    }

    private fun hasRecordPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
    }

    private fun loadModel() {
        statusText.text = getString(R.string.status_loading)
        Thread {
            try {
                val loaded = AsrEngine(this)
                runOnUiThread {
                    engine = loaded
                    statusText.text = getString(R.string.status_ready)
                    startButton.isEnabled = true
                    debugText.text = "调试信息：上下文 ${loaded.contextSamples} 采样点，" +
                        "总步长 ${loaded.totalStride}，感受野 ${loaded.receptiveField}"
                }
            } catch (error: Throwable) {
                runOnUiThread {
                    val message = if (error is IOException) {
                        getString(R.string.model_missing)
                    } else {
                        "${getString(R.string.status_stopped)}\n${error.message ?: error}"
                    }
                    statusText.text = message
                    startButton.isEnabled = false
                    Toast.makeText(this, "模型加载失败", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun toggleRecording() {
        if (recording) stopRecorder() else startRecorder()
    }

    private fun startRecorder() {
        val current = engine ?: return
        if (!hasRecordPermission()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_RECORD)
            return
        }

        try {
            current.reset()
            chunkCount = 0
            totalInferenceMs = 0L
            resultText.text = ""

            val audio = AudioRecorder(current.sampleRate, CHUNK_SAMPLES) { chunk ->
                handleChunk(current, chunk)
            }
            audio.start()
            recorder = audio
            recording = true
            startButton.setText(R.string.stop)
            statusText.text = getString(R.string.status_recording)
        } catch (error: Throwable) {
            statusText.text = "录音启动失败：${error.message ?: error}"
        }
    }

    private fun stopRecorder() {
        if (!recording) return
        recorder?.stop()
        recorder = null
        recording = false
        startButton.setText(R.string.start)
        statusText.text = getString(R.string.status_stopped)

        engine?.flushText()?.let { finalText ->
            if (finalText.isNotEmpty()) {
                resultText.text = finalText
            }
        }
    }

    private fun clearText() {
        engine?.reset()
        chunkCount = 0
        totalInferenceMs = 0L
        resultText.text = getString(R.string.result_hint)
        debugText.text = getString(R.string.debug_initial)
    }

    private fun handleChunk(current: AsrEngine, chunk: ShortArray) {
        val text = current.acceptChunk(chunk)
        chunkCount++
        totalInferenceMs += current.lastInferenceMs

        runOnUiThread {
            resultText.text = if (text.isEmpty()) "…" else text
            val average = if (chunkCount == 0) 0L else totalInferenceMs / chunkCount
            debugText.text = "调试信息：块=$chunkCount，输出帧=${current.totalFrames}，" +
                "平均推理=${average}ms，最近=${current.lastInferenceMs}ms"
        }
    }

    companion object {
        private const val REQUEST_RECORD = 1
        private const val CHUNK_SAMPLES = 1600
    }
}
