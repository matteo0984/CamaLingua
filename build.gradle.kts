buildscript {
    dependencies {
        // AGP 9 include Kotlin; qui se ne allinea la versione al plugin Compose.
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.3.20")
    }
}

plugins {
    id("com.android.application") version "9.0.1" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.20" apply false
}
