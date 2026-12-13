import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    // The app's UI as an Android library; the app itself, with MainActivity, is the androidApp module, because AGP
    // no longer supports com.android.application next to the multiplatform plugin.
    android {
        namespace = "org.erbeenjoyers.drinkwater.composeapp"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_11)
        }
        // Packs the Compose resources (strings, fonts) into the library, so the app gets them.
        androidResources {
            enable = true
        }
        // Runs commonTest on the JVM: ./gradlew :composeApp:testAndroidHostTest
        withHostTest { }
    }
    
    // No iosX64 (simulators on Intel Macs): Compose Multiplatform 1.12 no longer publishes it.
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "ComposeApp"
            isStatic = true
        }
    }

    // The web app, for iPhones without an Apple developer account: see docs/development.md.
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        outputModuleName.set("composeApp")
        browser {
            commonWebpackConfig {
                outputFileName = "composeApp.js"
            }
        }
        binaries.executable()
    }
    
    sourceSets {
        
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material)
            implementation(libs.compose.material.icons.core)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.ui.tooling.preview)
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.androidx.lifecycle.viewmodel.compose)
            implementation(libs.androidx.lifecycle.runtime.compose)
            implementation(libs.kotlinx.datetime)
            implementation(libs.multiplatform.settings)
            implementation(libs.qrose)
            implementation(projects.shared)
        }
        wasmJsMain.dependencies {
            // Time zone rules for kotlinx-datetime; without them only UTC and fixed offsets work in the browser.
            implementation(npm("@js-joda/timezone", libs.versions.jsJodaTimezone.get()))
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.multiplatform.settings.test)
        }
    }
}

// Keeps the WebAssembly function names in the optimized web app, which binaryen otherwise strips: without them a
// stack trace from someone's browser is only $func1234 numbers, and the CI build can't be matched to a local one.
tasks.withType<org.jetbrains.kotlin.gradle.targets.wasm.binaryen.BinaryenExec>().configureEach {
    binaryenArguments.add("--debuginfo")
}
