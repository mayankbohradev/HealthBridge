package dev.healthbridge

import org.junit.Test

class SamsungRuntimeTest {
    // The local AAR has no POM. Its Binder decoder only loads these types on a real read.
    @Test fun samsungBinderDependenciesAreOnTheClasspath() {
        for (type in listOf("kotlinx.parcelize.Parceler", "kotlinx.parcelize.Parceler\$DefaultImpls",
            "com.google.gson.Gson", "androidx.databinding.DataBinderMapper")) {
            Class.forName(type, false, javaClass.classLoader)
        }
    }
}
