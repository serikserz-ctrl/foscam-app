private fun stopAudioStream() {
        isAudioPlaying = false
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
