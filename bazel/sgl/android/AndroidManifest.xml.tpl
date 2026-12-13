<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android"
    xmlns:tools="http://schemas.android.com/tools">
@GLES_FEATURE@@ORIENTATION_FEATURES@    <application
        android:allowBackup="false"
        android:label="@LABEL@"
@APPLICATION_ICON@        android:supportsRtl="true">
@FIREBASE_METADATA@@ADMOB_APPLICATION_ID_METADATA@@PLAY_GAMES_METADATA@        <activity
            android:name=".MainActivity"
            android:configChanges="keyboardHidden|orientation|screenSize"
            android:exported="true"
            android:label="@LABEL@"
            android:screenOrientation="@SCREEN_ORIENTATION@"
            android:theme="@android:style/Theme.Material.NoActionBar">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
