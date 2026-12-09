package com.runlog.app;

import android.app.Application;

/** 进程入口：仅用于登记 Application Context。 */
public class RunLogApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AppContext.install(this);
    }
}
