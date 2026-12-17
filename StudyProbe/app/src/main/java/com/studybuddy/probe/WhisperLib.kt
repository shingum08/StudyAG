package com.studybuddy.probe

/** whisper.cpp 네이티브 라이브러리(libstudywhisper.so) 연결부. */
object WhisperLib {
    init {
        System.loadLibrary("studywhisper")
    }

    /** 모델을 읽어 컨텍스트 포인터를 돌려준다. 실패하면 0. */
    external fun initContext(modelPath: String): Long

    /** 16kHz 모노 float 오디오를 받아쓴다. 반환값 첫 줄 = 언어 코드, 나머지 = 글. */
    external fun transcribe(ctx: Long, threads: Int, audio: FloatArray, lang: String, audioCtx: Int): String

    external fun freeContext(ctx: Long)

    external fun systemInfo(): String
}
