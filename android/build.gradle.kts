buildscript {
    dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.5.0") }
}
plugins {
    id("com.android.application") version "9.5.3" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
}
// build output stays out of the (possibly synced) source folder
allprojects {
    layout.buildDirectory.set(File(System.getProperty("user.home"), "Android/build/donamail/${project.name}"))
}
