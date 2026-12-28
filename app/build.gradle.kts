plugins{id("com.android.application");id("org.jetbrains.kotlin.android");id("org.jetbrains.kotlin.plugin.compose")}
android{namespace="com.gentastic.isle";compileSdk=36
 defaultConfig{applicationId="com.gentastic.isle";minSdk=31;targetSdk=35;versionCode=47;versionName="0.33.0"}
 // Sideload signing: stable release keystore from CI secrets when
 // set (ISLE_KEYSTORE_FILE etc., decoded by build.yml from
 // ISLE_KEYSTORE_B64, cert SHA-256 pinned in CI). Without secrets
 // CI falls back to the cached debug keystore so releases still
 // ship; that key can rotate on cache eviction and break updates
 // (INSTALL_FAILED_UPDATE_INCOMPATIBLE, v0.10.2 -> v0.12.0), so
 // the secrets remain the permanent fix.
 // Never commit a keystore: this repo is public and a committed private
 // key lets anyone sign "updates" as Isle.
 signingConfigs{create("releaseStable"){
  val ks=System.getenv("ISLE_KEYSTORE_FILE")
  if(!ks.isNullOrBlank()){storeFile=file(ks);storeType="PKCS12"
   storePassword=System.getenv("ISLE_KEYSTORE_PASSWORD")
   keyAlias=System.getenv("ISLE_KEY_ALIAS")?:"isle"
   keyPassword=System.getenv("ISLE_KEY_PASSWORD")
    ?:System.getenv("ISLE_KEYSTORE_PASSWORD")}}}
 buildTypes{release{isMinifyEnabled=true;isShrinkResources=true
  signingConfig=if(!System.getenv("ISLE_KEYSTORE_FILE").isNullOrBlank())
   signingConfigs.getByName("releaseStable")
  else signingConfigs.getByName("debug")
  proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))}
  create("profileable"){initWith(getByName("release"))
   isProfileable=true;isDebuggable=false}}
 buildFeatures{compose=true;buildConfig=true}
 compileOptions{sourceCompatibility=JavaVersion.VERSION_17;targetCompatibility=JavaVersion.VERSION_17}
}
// Kotlin 2.3 removed android.kotlinOptions; jvmTarget now lives in the
// top-level kotlin.compilerOptions DSL (must match compileOptions 17).
kotlin{compilerOptions{jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)}}
dependencies{
 val bom=platform("androidx.compose:compose-bom:2026.02.00")
 implementation(bom);implementation("androidx.compose.ui:ui");implementation("androidx.compose.ui:ui-graphics")
 implementation("androidx.compose.material3:material3");implementation("androidx.activity:activity-compose:1.9.3")
 implementation("androidx.core:core-ktx:1.15.0");implementation("androidx.lifecycle:lifecycle-service:2.8.7")
 implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
 implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
 implementation("androidx.savedstate:savedstate-ktx:1.2.1")
 implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
 // Kyant0 Backdrop: real liquid glass (vibrancy->blur->lens refraction)
 // over our OWN recorded backdrop -- the BitChord recipe. In-app tab
 // bar + Search card. Cannot sample other apps (no library can).
 // Pinned 1.0.6, NOT 2.x: backdrop 2.0.2 AAR metadata demands
 // minCompileSdk 37.2 (+Kotlin 2.4/Compose 1.13 transitives), which
 // failed checkDebugAarMetadata on compileSdk 35. 1.0.6 is the same
 // drawBackdrop/lens(depthEffect) API with minCompileSdk 36, matching
 // compileSdk 36 / Kotlin 2.3.10 / Compose BOM 2026.02.00 (ui 1.10.3).
 implementation("io.github.kyant0:backdrop:1.0.6")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20240303")}
