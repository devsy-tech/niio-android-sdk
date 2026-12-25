plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    `maven-publish`
}

// JitPack sets VERSION to the git tag it builds.
val sdkVersion: String = System.getenv("VERSION") ?: providers.gradleProperty("sdkVersion").get()

android {
    namespace = "ai.niio.chat"
    compileSdk = 35
    resourcePrefix = "niio_"

    defaultConfig {
        minSdk = 26
        consumerProguardFiles("consumer-rules.pro")
        buildConfigField("String", "SDK_VERSION", "\"$sdkVersion\"")
    }

    buildFeatures { buildConfig = true }

    buildTypes {
        getByName("release") { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }

    publishing {
        singleVariant("release") { withSourcesJar() }
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

publishing {
    publications {
        register<MavenPublication>("release") {
            groupId = "com.github.devsy-tech"
            artifactId = "niio-android-sdk"
            version = sdkVersion
            afterEvaluate { from(components["release"]) }
            pom {
                name.set("Niio Android SDK")
                description.set("Niio chat support (the Niio chat widget) inside Android apps.")
                url.set("https://github.com/devsy-tech/niio-android-sdk")
            }
        }
    }
}
