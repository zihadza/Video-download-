package com.zihad.fileeditor

class NativeBridge {
    companion object {
        init {
            System.loadLibrary("native_core")
        }
    }
    external fun helloNative(): String
}
