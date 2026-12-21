private fun stopAudioStream() {
        isAudioPlaying = false
    }
    companion object {
        private val IMA_INDEX_TABLE = intArrayOf(
            -1, -1, -1, -1, 2, 4, 6, 8,
            -1, -1, -1, -1, 2, 4, 6, 8
        )

        private val IMA_STEP_TABLE = intArrayOf(
            7, 8, 9, 10, 11, 12, 13, 14, 16, 17,
            19, 21, 23, 25, 28, 31, 34, 37, 41, 45,
            50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
            130, 143, 157, 173, 190, 209, 230, 253, 279, 307,
            337, 371, 408, 449, 494, 544, 598, 658, 724, 796,
            876, 963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066,
            2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358,
            5894, 6484, 7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899,
            15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767
        )
    }

    private fun decodeImaAdpcm(
        data: ByteArray,
        offset: Int,
        length: Int,
        initPredictor: Int,
        initStepIndex: Int
    ): Triple<ShortArray, Int, Int> {
        val samples = ShortArray(length * 2)
        var predictor = initPredictor
        var stepIndex = initStepIndex.coerceIn(0, 88)
        var outPos = 0

        for (i in offset until (offset + length)) {
            val byteVal = data[i].toInt() and 0xFF
            for (nibbleIdx in 0..1) {
                val code = if (nibbleIdx == 0) (byteVal and 0x0F) else ((byteVal shr 4) and 0x0F)
                val step = IMA_STEP_TABLE[stepIndex]
                var diff = step shr 3
                if ((code and 1) != 0) diff += step shr 2
                if ((code and 2) != 0) diff += step shr 1
                if ((code and 4) != 0) diff += step

                predictor = if ((code and 8) != 0) predictor - diff else predictor + diff
                predictor = predictor.coerceIn(-32768, 32767)

                stepIndex = (stepIndex + IMA_INDEX_TABLE[code]).coerceIn(0, 88)
                samples[outPos++] = predictor.toShort()
            }
        }
        return Triple(samples, predictor, stepIndex)
    }
}
