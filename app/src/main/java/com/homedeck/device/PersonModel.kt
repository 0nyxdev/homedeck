package com.homedeck.device

import java.io.DataInputStream
import java.io.InputStream

/**
 * Google's small "is there a person in this picture" network (MobileNet, 96x96 grey), run in plain Kotlin: no native
 * library, no dependency. The weights are `assets/person.bin`, made by `scripts/person-model.py`.
 *
 * Values are whole numbers 0-255 between layers, as the network was trained for. Not safe for two threads at once.
 */
class PersonModel(weights: InputStream) {
    private class Layer(val depthwise: Boolean, val stride: Int, val inputs: Int, val outputs: Int, val weights: ByteArray, val bias: IntArray, val scale: FloatArray)

    private val layers = DataInputStream(weights.buffered()).use { d ->
        List(LAYERS) {
            val depthwise = d.readByte().toInt() == 1
            val stride = d.readByte().toInt()
            val inputs = d.readShort().toInt()
            val outputs = d.readShort().toInt()
            val w = ByteArray(if (depthwise) KERNEL * KERNEL * outputs else inputs * outputs).also(d::readFully)
            // The sums below walk one input across every output, so lay a 1x1 layer's weights out that way round.
            val laid = if (depthwise) w else ByteArray(w.size) { w[it % outputs * inputs + it / outputs] }
            Layer(depthwise, stride, inputs, outputs, laid, IntArray(outputs) { d.readInt() }, FloatArray(outputs) { d.readFloat() })
        }
    }
    private val sums = IntArray(layers.maxOf { it.outputs })
    private val buffers = Array(2) { IntArray(SIZE / 2 * (SIZE / 2) * 16) }

    /** How sure it is that [picture], [SIZE] x [SIZE] brightnesses of 0-255, has a person in it: 0 to 1. */
    fun score(picture: IntArray): Float {
        require(picture.size == SIZE * SIZE)
        var x = IntArray(picture.size) { picture[it] - 127 } // the input's own zero is 127
        var side = SIZE
        for ((i, layer) in layers.withIndex()) {
            if (i == layers.lastIndex) break
            val y = buffers[i % 2]
            val out = (side + layer.stride - 1) / layer.stride
            if (layer.depthwise) depthwise(layer, x, side, y, out) else pointwise(layer, x, side * side, y)
            x = y
            side = out
        }
        // Average what is left of the picture, then weigh up the two answers: nobody, somebody.
        val last = layers.last()
        val cells = side * side
        val answers = FloatArray(2) { last.bias[it].toFloat() }
        for (c in 0 until last.inputs) {
            var sum = 0
            for (p in 0 until cells) sum += x[p * last.inputs + c]
            val mean = (sum + cells / 2) / cells
            for (o in 0..1) answers[o] += (mean * last.weights[c * 2 + o]).toFloat()
        }
        val difference = (answers[0] * last.scale[0] - answers[1] * last.scale[1]) * ANSWER_STEP
        return (1.0 / (1.0 + kotlin.math.exp(difference.toDouble()))).toFloat()
    }

    private fun depthwise(layer: Layer, x: IntArray, side: Int, y: IntArray, out: Int) {
        val n = layer.outputs
        val w = layer.weights
        val step = if (layer.inputs == 1) 0 else 1 // the first layer makes every output from the one grey channel
        val before = if (layer.stride == 1) 1 else 0
        for (oy in 0 until out) for (ox in 0 until out) {
            layer.bias.copyInto(sums)
            for (ky in 0 until KERNEL) {
                val iy = oy * layer.stride + ky - before
                if (iy !in 0 until side) continue
                for (kx in 0 until KERNEL) {
                    val ix = ox * layer.stride + kx - before
                    if (ix !in 0 until side) continue
                    val from = (iy * side + ix) * layer.inputs
                    val k = (ky * KERNEL + kx) * n
                    if (step == 0) for (c in 0 until n) sums[c] += x[from] * w[k + c]
                    else for (c in 0 until n) sums[c] += x[from + c] * w[k + c]
                }
            }
            store(layer, y, (oy * out + ox) * n)
        }
    }

    private fun pointwise(layer: Layer, x: IntArray, cells: Int, y: IntArray) {
        val n = layer.outputs
        val w = layer.weights
        for (p in 0 until cells) {
            layer.bias.copyInto(sums)
            for (i in 0 until layer.inputs) {
                val v = x[p * layer.inputs + i]
                if (v == 0) continue // much of every layer is zero
                val k = i * n
                for (o in 0 until n) sums[o] += v * w[k + o]
            }
            store(layer, y, p * n)
        }
    }

    private fun store(layer: Layer, y: IntArray, at: Int) {
        val scale = layer.scale
        for (o in 0 until layer.outputs) {
            val s = sums[o]
            y[at + o] = if (s <= 0) 0 else minOf((s * scale[o] + 0.5f).toInt(), 255)
        }
    }

    companion object {
        const val SIZE = 96
        private const val KERNEL = 3
        private const val LAYERS = 28
        private const val ANSWER_STEP = 0.01251875f
    }
}
