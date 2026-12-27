plugins { id("com.android.application") }

android {
    namespace = "app.oneroutine"
    compileSdk = 37
    defaultConfig {
        applicationId = "app.oneroutine"
        minSdk = 29
        targetSdk = 37
        versionCode = 3
        versionName = "1.2.0"
    }
    buildFeatures { buildConfig = true }
    // The SESL libraries are built for Java 24.
    compileOptions { sourceCompatibility = JavaVersion.VERSION_24; targetCompatibility = JavaVersion.VERSION_24 }
    lint {
        // SESL ships AppCompat under another name, which these checks do not recognise.
        disable += listOf("AppCompatResource", "PrivateResource")
    }
    testOptions { unitTests.isIncludeAndroidResources = true }
}

// SESL modules replace these AndroidX and Material modules. Having both would define every class twice.
configurations.configureEach {
    for (m in listOf("core:core", "core:core-ktx", "customview:customview", "coordinatorlayout:coordinatorlayout", "drawerlayout:drawerlayout",
        "viewpager2:viewpager2", "viewpager:viewpager", "appcompat:appcompat", "fragment:fragment", "fragment:fragment-ktx",
        "recyclerview:recyclerview", "slidingpanelayout:slidingpanelayout", "swiperefreshlayout:swiperefreshlayout", "preference:preference"))
        exclude("androidx." + m.substringBefore(':'), m.substringAfter(':'))
    exclude("com.google.android.material", "material")
}

dependencies {
    implementation("sesl.androidx.core:core:1.19.0+1.0.29-sesl9+rev6")
    implementation("sesl.androidx.appcompat:appcompat:1.8.0+1.0.38-sesl9+rev8")
    implementation("sesl.androidx.picker:picker-basic:1.0.8+1.0.8-sesl9+rev3")
    implementation("sesl.com.google.android.material:material:1.14.0+1.0.47-sesl9+rev14")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    testImplementation("org.robolectric:robolectric:4.16")
}
