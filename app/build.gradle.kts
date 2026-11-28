import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.tempmail.qzkfwy"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    fun loadDotEnv(fileName: String): Map<String, String> {
      val file = rootProject.file(fileName)
      if (!file.exists()) return emptyMap()
      val map = mutableMapOf<String, String>()
      file.readLines().forEach { rawLine ->
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) return@forEach
        val idx = line.indexOf('=')
        if (idx > 0) {
          val k = line.substring(0, idx).trim().removePrefix("export ").trim()
          val v = line.substring(idx + 1).trim().trim('"', '\'')
          if (k.isNotEmpty() && v.isNotEmpty()) {
            map[k] = v
          }
        }
      }
      return map
    }

    val envFileMap = loadDotEnv(".env")
    val envExampleMap = loadDotEnv(".env.example")

    fun resolveAppConfig(vararg keys: String, placeholder: String): String {
      for (key in keys) {
        val fromEnv = providers.environmentVariable(key).orNull?.trim()?.trim('"', '\'')
        if (!fromEnv.isNullOrBlank() && fromEnv != placeholder) return fromEnv
        val fromGradleProp = providers.gradleProperty(key).orNull?.trim()?.trim('"', '\'')
        if (!fromGradleProp.isNullOrBlank() && fromGradleProp != placeholder) return fromGradleProp
        val fromDotEnv = envFileMap[key]?.trim()?.trim('"', '\'')
        if (!fromDotEnv.isNullOrBlank() && fromDotEnv != placeholder) return fromDotEnv
      }
      for (key in keys) {
        val fromExample = envExampleMap[key]?.trim()?.trim('"', '\'')
        if (!fromExample.isNullOrBlank()) return fromExample
      }
      return placeholder
    }

    fun quoteForBuildConfig(value: String): String =
      "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    val resolvedSupabaseUrl = resolveAppConfig(
      "SUPABASE_URL",
      "NEXT_PUBLIC_SUPABASE_URL",
      "VITE_SUPABASE_URL",
      "SUPABASE_PROJECT_URL",
      "SUPABASE_BACKEND_URL",
      placeholder = "YOUR_SUPABASE_URL"
    )
    val resolvedSupabaseAnonKey = resolveAppConfig(
      "SUPABASE_ANON_KEY",
      "SUPABASE_KEY",
      "SUPABASE_API_KEY",
      "SUPABASE_PUBLISHABLE_KEY",
      "NEXT_PUBLIC_SUPABASE_ANON_KEY",
      "VITE_SUPABASE_ANON_KEY",
      placeholder = "YOUR_SUPABASE_ANON_KEY"
    )
    val resolvedGoogleClientId = resolveAppConfig(
      "GOOGLE_CLIENT_ID",
      "GOOGLE_WEB_CLIENT_ID",
      placeholder = ""
    )

    buildConfigField("String", "SUPABASE_URL", quoteForBuildConfig(resolvedSupabaseUrl))
    buildConfigField("String", "SUPABASE_ANON_KEY", quoteForBuildConfig(resolvedSupabaseAnonKey))
    buildConfigField("String", "GOOGLE_CLIENT_ID", quoteForBuildConfig(resolvedGoogleClientId))
  }

  signingConfigs {
    create("release") {
      val envKsPath = System.getenv("KEYSTORE_PATH")
      val envKsFile = System.getenv("KEYSTORE_FILE")
      val hasCustomUploadKey = file("${rootDir}/app/upload-key.jks").exists() || 
                               file("${rootDir}/my-upload-key.jks").exists() || 
                               !envKsPath.isNullOrBlank() || 
                               !envKsFile.isNullOrBlank()
      val keystorePath = when {
        !envKsPath.isNullOrBlank() -> envKsPath
        !envKsFile.isNullOrBlank() -> if (file(envKsFile).isAbsolute) envKsFile else "${rootDir}/$envKsFile"
        file("${rootDir}/app/upload-key.jks").exists() -> "${rootDir}/app/upload-key.jks"
        file("${rootDir}/my-upload-key.jks").exists() -> "${rootDir}/my-upload-key.jks"
        else -> "${rootDir}/debug.keystore"
      }
      storeFile = file(keystorePath)
      
      val storePwd = System.getenv("STORE_PASSWORD") ?: System.getenv("KEY_STORE_PASSWORD")
      storePassword = if (!storePwd.isNullOrBlank()) storePwd else "android"
      
      val keyAliasEnv = System.getenv("KEY_ALIAS") ?: System.getenv("ALIAS") ?: System.getenv("RELEASE_KEY_ALIAS")
      keyAlias = when {
        !keyAliasEnv.isNullOrBlank() -> keyAliasEnv
        hasCustomUploadKey -> "upload"
        else -> "androiddebugkey"
      }
      
      val keyPwd = System.getenv("KEY_PASSWORD") ?: System.getenv("RELEASE_KEY_PASSWORD")
      keyPassword = if (!keyPwd.isNullOrBlank()) keyPwd else "android"
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug { signingConfig = signingConfigs.getByName("debugConfig") }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("SUPABASE_URL")
  ignoreList.add("SUPABASE_ANON_KEY")
  ignoreList.add("GOOGLE_CLIENT_ID")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.work.runtime.ktx)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Firebase Auth with Google Sign-In requires all of the following to be uncommented together.
  // If you are using Firebase Auth with other providers (e.g. Email/Password), you may only need
  // firebase-auth.
  // implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play.services)
  implementation(libs.googleid)
  implementation(libs.clerk.android)
  // implementation(libs.firebase.appcheck.recaptcha)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  implementation(libs.logging.interceptor)
  implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
