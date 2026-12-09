package com.runlog.app;

import android.app.Application;
import android.content.Context;

/**
 * 持有 Application Context，供不直接依赖 Activity 的组件使用。
 *
 * <p>跑步会话由 {@code RunSessionController} 在后台线程驱动，它拿不到 Activity，
 * 但前台保活服务需要 Context 才能启动。这里在进程启动时保存一次
 * Application Context（生命周期等同进程，不会泄漏 Activity）。
 */
public final class AppContext {

    private static volatile Context application;

    private AppContext() {
    }

    public static void install(Application app) {
        if (app != null) {
            application = app.getApplicationContext();
        }
    }

    /** 未初始化时返回 null，调用方需自行判空。 */
    public static Context get() {
        return application;
    }
}
