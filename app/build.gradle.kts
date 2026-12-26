plugins{id("com.android.application");id("org.jetbrains.kotlin.android");id("org.jetbrains.kotlin.plugin.compose")}
android{namespace="com.gentastic.isle";compileSdk=35
 defaultConfig{applicationId="com.gentastic.isle";minSdk=31;targetSdk=35;versionCode=22;versionName="0.11.0"}
 // Sideload signing, in priority order:
 //  1. Stable release keystore from CI secrets (ISLE_KEYSTORE_FILE etc.,
 //     decoded by build.yml from ISLE_KEYSTORE_B64) — survives cache
 //     eviction, so update-over-previous never breaks.
 //  2. CI-cached debug key (fallback until the secret is set; cache
 //     eviction would rotate the key and break in-app updates).
 // Never commit a keystore: this repo is public and a committed private
 // key lets anyone sign "updates" as Isle.
 signingConfigs{create("releaseStable"){
  val ks=System.getenv("ISLE_KEYSTORE_FILE")
  if(!ks.isNullOrBlank()){storeFile=file(ks)
   storePassword=System.getenv("ISLE_KEYSTORE_PASSWORD")
   keyAlias=System.getenv("ISLE_KEY_ALIAS")?:"isle"
   keyPassword=System.getenv("ISLE_KEY_PASSWORD")
    ?:System.getenv("ISLE_KEYSTORE_PASSWORD")}}}
 buildTypes{release{isMinifyEnabled=true;isShrinkResources=true
  signingConfig=if(!System.getenv("ISLE_KEYSTORE_FILE").isNullOrBlank())
   signingConfigs.getByName("releaseStable")
  else signingConfigs.getByName("debug")
  proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))}}
 buildFeatures{compose=true;buildConfig=true}
 compileOptions{sourceCompatibility=JavaVersion.VERSION_17;targetCompatibility=JavaVersion.VERSION_17}
 kotlinOptions{jvmTarget="17"}}
dependencies{
 val bom=platform("androidx.compose:compose-bom:2024.12.01")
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
 implementation("io.github.kyant0:backdrop:2.0.2")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.json:json:20240303")}
