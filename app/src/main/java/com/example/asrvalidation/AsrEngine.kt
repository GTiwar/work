package com.example.asrvalidation

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.pytorch.IValue
import org.pytorch.Module
import org.pytorch.Tensor
import java.io.File
import java.io.FileOutputStream

class AsrEngine(context: Context) {
    private val module: Module
    private val decoder: CtcDecoder

    val vocab: List<String>
    val sampleRate: Int
    val blankId: Int
    val totalStride: Int
    val receptiveField: Int
    val contextSamples: Int

    var lastInferenceMs: Long = 0L
        private set
    var totalFrames: Int = 0
        private set

    private var leftover = FloatArray(0)

    init {
        val meta = JSONObject(readAsset(context, "model.meta.json"))
        sampleRate = meta.optInt("sample_rate", 16000)
        blankId = meta.optInt("blank_id", 0)
        totalStride = meta.optInt("total_stride", 320)
        receptiveField = meta.optInt("receptive_field_samples", totalStride * 5)
        contextSamples = if (meta.has("context_samples")) {
            meta.optInt("context_samples")
        } else {
            maxOf(0, receptiveField - totalStride)
        }

        val vocabObject = JSONObject(readAsset(context, "model.vocab.json"))
        val tokens = vocabObject.optJSONArray("tokens") ?: JSONArray()
        vocab = buildVocab(tokens)

        decoder = CtcDecoder(blankId)
        module = Module.load(copyAsset(context, "model.ptl").absolutePath)
    }

    fun acceptChunk(chunk: ShortArray): String {
        val floats = FloatArray(chunk.size) { chunk[it] / 32768f }
        val combined = FloatArray(leftover.size + floats.size)
        System.arraycopy(leftover, 0, combined, 0, leftover.size)
        System.arraycopy(floats, 0, combined, leftover.size, floats.size)

        val output = runModel(combined)
        val shape = output.shape()
        val frames = shape[1].toInt()
        val vocabSize = shape[2].toInt()
        val probs = output.dataAsFloatArray

        val skipFrames = (contextSamples + totalStride - 1) / totalStride
        for (frame in skipFrames until frames) {
            consumeFrame(probs, frame, vocabSize)
        }

        leftover = tail(combined, contextSamples)
        return currentText()
    }

    fun flushText(): String {
        if (leftover.isNotEmpty()) {
            val output = runModel(leftover)
            val shape = output.shape()
            val frames = shape[1].toInt()
            val vocabSize = shape[2].toInt()
            val probs = output.dataAsFloatArray
            val skipFrames = (contextSamples + totalStride - 1) / totalStride
            for (frame in skipFrames until frames) {
                consumeFrame(probs, frame, vocabSize)
            }
        }
        val text = currentText()
        reset()
        return text
    }

    fun reset() {
        leftover = FloatArray(0)
        decoder.reset()
        totalFrames = 0
        lastInferenceMs = 0L
    }

    fun currentText(): String = decoder.text(vocab)

    private fun consumeFrame(probs: FloatArray, frame: Int, vocabSize: Int) {
        val offset = frame * vocabSize
        val frameProbs = probs.copyOfRange(offset, offset + vocabSize)
        decoder.step(frameProbs)
        totalFrames++
    }

    private fun runModel(waveform: FloatArray): Tensor {
        val input = Tensor.fromBlob(waveform, longArrayOf(1, waveform.size.toLong()))
        val started = System.currentTimeMillis()
        val output = module.forward(IValue.from(input)).toTensor()
        lastInferenceMs = System.currentTimeMillis() - started
        return output
    }

    private fun tail(source: FloatArray, count: Int): FloatArray {
        val keep = minOf(count, source.size)
        val result = FloatArray(keep)
        System.arraycopy(source, source.size - keep, result, 0, keep)
        return result
    }

    private fun buildVocab(tokens: JSONArray): List<String> {
        val result = mutableListOf("<blank>", "<unk>")
        for (i in 0 until tokens.length()) {
            result.add(tokens.getString(i))
        }
        return result
    }

    companion object {
        private fun readAsset(context: Context, name: String): String {
            return context.assets.open(name).bufferedReader().use { it.readText() }
        }

        private fun copyAsset(context: Context, name: String): File {
            val target = File(context.filesDir, name)
            context.assets.open(name).use { input ->
                FileOutputStream(target).use { output ->
                    input.copyTo(output)
                }
            }
            return target
        }
    }
}
