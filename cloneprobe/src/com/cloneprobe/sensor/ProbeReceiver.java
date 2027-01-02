package com.cloneprobe.sensor;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;
import java.io.File;
import java.io.FileOutputStream;

/** Logs boot and App Cloner sendBroadcast options into filesDir/broadcasts.log. */
public class ProbeReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent == null ? "null" : intent.getAction();
        Bundle b = intent == null ? null : intent.getExtras();
        String line = System.currentTimeMillis() + " BC action=" + action + " extras=" + b;
        Log.i("CLONEPROBE", line);
        try {
            File f = new File(context.getFilesDir(), "broadcasts.log");
            FileOutputStream fo = new FileOutputStream(f, true);
            try {
                fo.write((line + "\n").getBytes("UTF-8"));
            } finally {
                fo.close();
            }
        } catch (Throwable ignored) {
        }
    }
}
