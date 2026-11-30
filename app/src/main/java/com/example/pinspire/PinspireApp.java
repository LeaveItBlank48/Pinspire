package com.example.pinspire;

import android.app.Application;

import com.example.pinspire.data.AppExecutors;
import com.example.pinspire.data.AppSettings;
import com.example.pinspire.data.CloudSync;
import com.example.pinspire.data.Social;
import com.example.pinspire.data.PinRepository;
import com.example.pinspire.data.PixabayClient;

public class PinspireApp extends Application {
    @Override public void onCreate() {
        super.onCreate();
        AppSettings.applyTheme(this);
        PinRepository.get(this);
        CloudSync.get(this).start();
        Social.get(this).start();
        AppExecutors.io(() -> PixabayClient.pruneCache(this));
    }
}
