package com.runlog.ui;

import android.app.Activity;

import com.runlog.data.AppConfig;
import com.runlog.data.ConfigStore;
import com.runlog.face.FaceProfileStore;
import com.runlog.log.FileLog;
import com.runlog.task.TaskRepository;
import com.runlog.task.TaskSummary;

import java.util.List;

/**
 * Shared contract decoupling the 4 tab views from MainActivity.
 */
public interface TabHostCallbacks {
    int TAB_ROUTE = 0;
    int TAB_EXEC = 1;
    int TAB_DATA = 2;
    int TAB_SETTINGS = 3;

    Activity activity();

    AppConfig config();

    List<TaskSummary> tasks();

    TaskRepository taskRepository();

    ConfigStore configStore();

    FileLog fileLog();

    FaceProfileStore faceProfileStore();

    void saveConfig(String eventReason);

    void reloadAll();

    void setTopStatus(String text, boolean isWarning);

    void switchToTab(int tabIndex);

    void openRouteForTask(TaskSummary task);

    void requestPickCaptureFile();

    void requestPickHistoryOrGeoJsonFile();

    void requestPickFenceFile();

    void requestPickFacePhoto();

    void requestImportFaceDetectionJson();

    void openFaceAnnotator();

    void refreshCurrentTab();

    void refreshTopShell();
}
