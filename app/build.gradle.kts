import java.io.File

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val resDir = File(projectDir, "src/main/res")
val drawableV26Dir = File(resDir, "drawable-v26").apply { mkdirs() }
val drawableDir = File(resDir, "drawable").apply { mkdirs() }
val xmlDir = File(resDir, "xml").apply { mkdirs() }
val layoutDir = File(resDir, "layout").apply { mkdirs() }

// 1. VYRO 6.0 Adaptive Launcher Icon (matches Showcase Board App Icon)
File(drawableDir, "ic_vyro_bg.xml").writeText(
    """
    <?xml version="1.0" encoding="utf-8"?>
    <vector xmlns:android="http://schemas.android.com/apk/res/android"
        android:width="108dp"
        android:height="108dp"
        android:viewportWidth="108"
        android:viewportHeight="108">
        <path android:fillColor="#FF090A0F" android:pathData="M0,0h108v108h-108z"/>
        <path android:fillColor="#FF121024" android:pathData="M54,54m-42,0a42,42 0,1 1,84 0a42,42 0,1 1,-84 0"/>
    </vector>
    """.trimIndent()
)

File(drawableDir, "ic_vyro_fg.xml").writeText(
    """
    <?xml version="1.0" encoding="utf-8"?>
    <vector xmlns:android="http://schemas.android.com/apk/res/android"
        android:width="108dp"
        android:height="108dp"
        android:viewportWidth="108"
        android:viewportHeight="108">
        <path
            android:fillColor="#388A5CF6"
            android:pathData="M36,33 Q36,26 42,29.5 L75,49.5 Q81,54 75,58.5 L42,78.5 Q36,82 36,75 Z"/>
        <path
            android:fillColor="#FF8A5CF6"
            android:pathData="M39,36 Q39,30 44.5,33.2 L72,49.8 Q77.5,54 72,58.2 L44.5,74.8 Q39,78 39,72 Z"/>
        <path
            android:fillColor="#FF6B3EE8"
            android:pathData="M39,54 L72,58.2 L44.5,74.8 Q39,78 39,72 Z"/>
        <path
            android:fillColor="#CC090A0F"
            android:pathData="M48,45 Q48,42 51,44 L62,51 Q65,54 62,57 L51,64 Q48,66 48,63 Z"/>
        <path
            android:strokeColor="#99C4B5FD"
            android:strokeWidth="1.2"
            android:fillColor="#00000000"
            android:pathData="M39.5,36.2 Q39.5,30.6 44.6,33.6 L71.6,50 Q76.8,54 71.6,58 L44.6,74.4 Q39.5,77.4 39.5,71.8 Z"/>
    </vector>
    """.trimIndent()
)

File(drawableDir, "ic_vyro_launcher.xml").writeText(
    """
    <?xml version="1.0" encoding="utf-8"?>
    <vector xmlns:android="http://schemas.android.com/apk/res/android"
        android:width="108dp"
        android:height="108dp"
        android:viewportWidth="108"
        android:viewportHeight="108">
        <path android:fillColor="#FF090A0F" android:pathData="M0,0h108v108h-108z"/>
        <path android:fillColor="#FF121024" android:pathData="M54,54m-42,0a42,42 0,1 1,84 0a42,42 0,1 1,-84 0"/>
        <path
            android:fillColor="#FF8A5CF6"
            android:pathData="M39,36 Q39,30 44.5,33.2 L72,49.8 Q77.5,54 72,58.2 L44.5,74.8 Q39,78 39,72 Z"/>
        <path
            android:fillColor="#CC090A0F"
            android:pathData="M48,45 Q48,42 51,44 L62,51 Q65,54 62,57 L51,64 Q48,66 48,63 Z"/>
    </vector>
    """.trimIndent()
)

File(drawableV26Dir, "ic_vyro_launcher.xml").writeText(
    """
    <?xml version="1.0" encoding="utf-8"?>
    <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
        <background android:drawable="@drawable/ic_vyro_bg"/>
        <foreground android:drawable="@drawable/ic_vyro_fg"/>
        <monochrome android:drawable="@drawable/ic_vyro_fg"/>
    </adaptive-icon>
    """.trimIndent()
)

File(xmlDir, "file_paths.xml").writeText(
    """
    <?xml version="1.0" encoding="utf-8"?>
    <paths xmlns:android="http://schemas.android.com/apk/res/android">
        <cache-path name="cache_root" path="." />
        <cache-path name="apk_updates" path="updates/" />
        <external-files-path name="ext_updates" path="Download/" />
    </paths>
    """.trimIndent()
)

File(layoutDir, "vyro_widget.xml").writeText(
    """
    <?xml version="1.0" encoding="utf-8"?>
    <FrameLayout xmlns:android="http://schemas.android.com/apk/res/android"
        android:id="@+id/widget_root"
        android:layout_width="match_parent"
        android:layout_height="match_parent"
        android:padding="2dp">

        <ImageView
            android:id="@+id/widget_bg"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:scaleType="fitXY" />

        <LinearLayout
            android:id="@+id/widget_wide_box"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:orientation="horizontal"
            android:layoutDirection="ltr"
            android:gravity="center_vertical"
            android:paddingStart="12dp"
            android:paddingEnd="10dp"
            android:paddingTop="8dp"
            android:paddingBottom="8dp">

            <ImageView
                android:id="@+id/widget_art_wide"
                android:layout_width="58dp"
                android:layout_height="58dp"
                android:scaleType="centerCrop"
                android:src="@drawable/ic_vyro_fg" />

            <LinearLayout
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:orientation="vertical"
                android:paddingStart="12dp"
                android:paddingEnd="6dp">

                <TextView
                    android:id="@+id/widget_title_wide"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:text="VYRO Music"
                    android:textColor="#FFFFFFFF"
                    android:textStyle="bold"
                    android:textSize="14sp"
                    android:shadowColor="#AA000000"
                    android:shadowDx="0"
                    android:shadowDy="1"
                    android:shadowRadius="3"
                    android:singleLine="true"
                    android:ellipsize="end" />

                <TextView
                    android:id="@+id/widget_artist_wide"
                    android:layout_width="match_parent"
                    android:layout_height="wrap_content"
                    android:text="Mohamed Tarek"
                    android:textColor="#FFD0D3DC"
                    android:textSize="11sp"
                    android:shadowColor="#AA000000"
                    android:shadowDx="0"
                    android:shadowDy="1"
                    android:shadowRadius="3"
                    android:singleLine="true"
                    android:ellipsize="end" />
            </LinearLayout>

            <ImageButton
                android:id="@+id/widget_prev_wide"
                android:layout_width="36dp"
                android:layout_height="36dp"
                android:background="@android:color/transparent"
                android:src="@android:drawable/ic_media_previous" />

            <ImageButton
                android:id="@+id/widget_play_wide"
                android:layout_width="42dp"
                android:layout_height="42dp"
                android:background="@android:color/transparent"
                android:src="@android:drawable/ic_media_play" />

            <ImageButton
                android:id="@+id/widget_next_wide"
                android:layout_width="36dp"
                android:layout_height="36dp"
                android:background="@android:color/transparent"
                android:src="@android:drawable/ic_media_next" />
        </LinearLayout>

        <LinearLayout
            android:id="@+id/widget_square_box"
            android:layout_width="match_parent"
            android:layout_height="match_parent"
            android:orientation="vertical"
            android:gravity="bottom|center_horizontal"
            android:paddingStart="12dp"
            android:paddingEnd="12dp"
            android:paddingTop="12dp"
            android:paddingBottom="12dp"
            android:visibility="gone">

            <ImageView
                android:id="@+id/widget_art_square"
                android:layout_width="82dp"
                android:layout_height="82dp"
                android:layout_marginBottom="8dp"
                android:scaleType="centerCrop"
                android:src="@drawable/ic_vyro_fg"
                android:visibility="gone" />

            <TextView
                android:id="@+id/widget_title_square"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:gravity="center"
                android:text="VYRO Music"
                android:textColor="#FFFFFFFF"
                android:textStyle="bold"
                android:textSize="14sp"
                android:shadowColor="#EE000000"
                android:shadowDx="0"
                android:shadowDy="2"
                android:shadowRadius="5"
                android:singleLine="true"
                android:ellipsize="end" />

            <TextView
                android:id="@+id/widget_artist_square"
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:gravity="center"
                android:text="Mohamed Tarek"
                android:textColor="#FFE0E2EC"
                android:textSize="11sp"
                android:shadowColor="#EE000000"
                android:shadowDx="0"
                android:shadowDy="1"
                android:shadowRadius="4"
                android:singleLine="true"
                android:ellipsize="end" />

            <LinearLayout
                android:layout_width="match_parent"
                android:layout_height="wrap_content"
                android:layout_marginTop="6dp"
                android:orientation="horizontal"
                android:layoutDirection="ltr"
                android:gravity="center">

                <ImageButton
                    android:id="@+id/widget_prev_square"
                    android:layout_width="38dp"
                    android:layout_height="38dp"
                    android:background="@android:color/transparent"
                    android:src="@android:drawable/ic_media_previous" />

                <ImageButton
                    android:id="@+id/widget_play_square"
                    android:layout_width="46dp"
                    android:layout_height="46dp"
                    android:layout_marginStart="6dp"
                    android:layout_marginEnd="6dp"
                    android:background="@android:color/transparent"
                    android:src="@android:drawable/ic_media_play" />

                <ImageButton
                    android:id="@+id/widget_next_square"
                    android:layout_width="38dp"
                    android:layout_height="38dp"
                    android:background="@android:color/transparent"
                    android:src="@android:drawable/ic_media_next" />
            </LinearLayout>
        </LinearLayout>
    </FrameLayout>
    """.trimIndent()
)

File(xmlDir, "vyro_widget_info.xml").writeText(
    """
    <?xml version="1.0" encoding="utf-8"?>
    <appwidget-provider xmlns:android="http://schemas.android.com/apk/res/android"
        android:minWidth="140dp"
        android:minHeight="70dp"
        android:minResizeWidth="110dp"
        android:minResizeHeight="60dp"
        android:targetCellWidth="3"
        android:targetCellHeight="2"
        android:updatePeriodMillis="1800000"
        android:initialLayout="@layout/vyro_widget"
        android:resizeMode="horizontal|vertical"
        android:widgetCategory="home_screen" />
    """.trimIndent()
)

base {
    archivesName.set("VYRO_MUSIC_6.0.5_TITAN")
}

android {
    namespace = "com.mohamedtarek.vyromusic"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.mohamedtarek.vyromusic"
        minSdk = 26
        targetSdk = 34
        versionCode = 24
        versionName = "6.0.5-TITAN"
    }

    val fixedKeystore = File(projectDir, "vyro.jks")
    val fixedKeyPass = (System.getenv("VYRO_KEY_PASS") ?: "vyro2026").trim()
    signingConfigs {
        if (fixedKeystore.exists()) {
            create("vyroFixed") {
                storeFile = fixedKeystore
                storePassword = fixedKeyPass
                keyAlias = "vyro"
                keyPassword = fixedKeyPass
            }
        }
    }

    buildTypes {
        debug {
            isDebuggable = false
            isMinifyEnabled = false
            if (fixedKeystore.exists()) {
                signingConfig = signingConfigs.getByName("vyroFixed")
            }
        }
        release {
            isMinifyEnabled = false
            if (fixedKeystore.exists()) {
                signingConfig = signingConfigs.getByName("vyroFixed")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
        freeCompilerArgs += listOf(
            "-opt-in=androidx.compose.material3.ExperimentalMaterial3Api",
            "-opt-in=androidx.compose.foundation.ExperimentalFoundationApi",
            "-opt-in=androidx.media3.common.util.UnstableApi",
            "-opt-in=kotlinx.coroutines.ExperimentalCoroutinesApi"
        )
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.02.02")
    implementation(composeBom)
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Media3: Audio + All-Format Video Engine + Cinema Player UI
    implementation("androidx.media3:media3-exoplayer:1.3.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.3.1")
    implementation("androidx.media3:media3-exoplayer-dash:1.3.1")
    implementation("androidx.media3:media3-session:1.3.1")
    implementation("androidx.media3:media3-ui:1.3.1")

    // Cloud Sync: Google Sign-In + Lightweight Drive v3 REST
    implementation("com.google.android.gms:play-services-auth:21.2.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Artwork & Dynamic Color Extraction
    implementation("io.coil-kt:coil-compose:2.6.0")
    implementation("androidx.palette:palette-ktx:1.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.7.3")
}
