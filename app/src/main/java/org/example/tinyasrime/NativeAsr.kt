package org.example.tinyasrime

object NativeAsr {
    init { System.loadLibrary("tinyasr_jni") }
    external fun initialize(modelDir: String): String?
    external fun begin(): String?
    /** Returns {"language":"zh|en|pending","events":[...]} */
    external fun push(samples: FloatArray): String
    external fun finish(): String
    external fun close()
}
