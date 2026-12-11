package com.guber.apkcloner.hooks;

import android.app.AppComponentFactory;
import android.app.Application;
import android.content.BroadcastReceiver;
import android.content.ContentProvider;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.app.Activity;
import android.app.Service;
import android.os.Bundle;
import android.util.Log;

import java.io.FileInputStream;
import java.lang.reflect.Method;

import top.canyie.pine.Pine;
import top.canyie.pine.PineConfig;

/**
 * Runs the signature hook before the original Application class is instantiated.
 *
 * Android 9+ invokes AppComponentFactory before Application construction. On Android 10+
 * instantiateClassLoader() is the earliest callback and also supplies the package name.
 * The original factory is retained in manifest meta-data and delegated to for every
 * component creation method.
 */
public final class HookAppComponentFactory extends AppComponentFactory {
    private static final String TAG = "SigSpoofFactory";
    private static final String META_ORIGINAL_FACTORY =
            "cloner.originalAppComponentFactory";

    private volatile boolean configured;
    private AppComponentFactory delegate;

    private synchronized void configure(ClassLoader cl, String packageName, ApplicationInfo suppliedInfo) {
        if (configured) return;

        String originalFactory = null;
        Bundle suppliedMeta = suppliedInfo != null ? suppliedInfo.metaData : null;
        if (suppliedMeta != null) {
            originalFactory = suppliedMeta.getString(META_ORIGINAL_FACTORY);
        }
        try {
            // Pine loads the injected libpine.so and disables hidden-API restrictions.
            // This lets us obtain the system context before the target Application exists.
            PineConfig.debug = true;
            PineConfig.debuggable = false;
            Pine.ensureInitialized();

            ApplicationInfo info = suppliedInfo;
            if (info == null || info.metaData == null) {
                Context systemContext = getSystemContext();
                info = systemContext.getPackageManager().getApplicationInfo(
                        packageName, PackageManager.GET_META_DATA);
            }

            Bundle meta = info.metaData;
            if (meta != null) {
                String factoryFromPackageManager = meta.getString(META_ORIGINAL_FACTORY);
                if (factoryFromPackageManager != null) {
                    originalFactory = factoryFromPackageManager;
                }
                SignatureSpoofing.install(info);
            } else {
                Log.w(TAG, "Clone manifest metadata is unavailable for " + packageName);
            }
        } catch (Throwable t) {
            // A failed hook must not prevent the original app factory from running.
            Log.e(TAG, "Early signature hook setup failed for " + packageName, t);
        }

        if (originalFactory != null && !originalFactory.isEmpty()
                && !getClass().getName().equals(originalFactory)) {
            try {
                Class<?> factoryClass = Class.forName(originalFactory, true, cl);
                delegate = (AppComponentFactory) factoryClass.getDeclaredConstructor().newInstance();
                Log.i(TAG, "Delegating component creation to " + originalFactory);
            } catch (Throwable t) {
                throw new RuntimeException("Unable to instantiate original AppComponentFactory: "
                        + originalFactory, t);
            }
        } else {
            Log.i(TAG, "No original AppComponentFactory; using platform defaults");
        }

        configured = true;
    }

    private static Context getSystemContext() throws Exception {
        Class<?> activityThread = Class.forName("android.app.ActivityThread");
        Method currentMethod = activityThread.getDeclaredMethod("currentActivityThread");
        currentMethod.setAccessible(true);
        Object thread = currentMethod.invoke(null);

        Method systemContextMethod = activityThread.getDeclaredMethod("getSystemContext");
        systemContextMethod.setAccessible(true);
        return (Context) systemContextMethod.invoke(thread);
    }

    private static String currentProcessPackage() {
        try (FileInputStream in = new FileInputStream("/proc/self/cmdline")) {
            byte[] bytes = new byte[256];
            int count = in.read(bytes);
            if (count <= 0) return null;
            String process = new String(bytes, 0, count, "UTF-8").replace("\u0000", "").trim();
            int colon = process.indexOf(':');
            return colon >= 0 ? process.substring(0, colon) : process;
        } catch (Throwable t) {
            Log.e(TAG, "Unable to read process name", t);
            return null;
        }
    }

    @Override
    public ClassLoader instantiateClassLoader(ClassLoader cl, ApplicationInfo aInfo) {
        configure(cl, aInfo.packageName, aInfo);
        AppComponentFactory original = delegate;
        return original != null ? original.instantiateClassLoader(cl, aInfo)
                : super.instantiateClassLoader(cl, aInfo);
    }

    @Override
    public Application instantiateApplication(ClassLoader cl, String className)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        if (!configured) configure(cl, currentProcessPackage(), null);
        AppComponentFactory original = delegate;
        return original != null ? original.instantiateApplication(cl, className)
                : super.instantiateApplication(cl, className);
    }

    @Override
    public Activity instantiateActivity(ClassLoader cl, String className, Intent intent)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory original = delegate;
        return original != null ? original.instantiateActivity(cl, className, intent)
                : super.instantiateActivity(cl, className, intent);
    }

    @Override
    public BroadcastReceiver instantiateReceiver(ClassLoader cl, String className, Intent intent)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory original = delegate;
        return original != null ? original.instantiateReceiver(cl, className, intent)
                : super.instantiateReceiver(cl, className, intent);
    }

    @Override
    public ContentProvider instantiateProvider(ClassLoader cl, String className)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory original = delegate;
        return original != null ? original.instantiateProvider(cl, className)
                : super.instantiateProvider(cl, className);
    }

    @Override
    public Service instantiateService(ClassLoader cl, String className, Intent intent)
            throws ClassNotFoundException, IllegalAccessException, InstantiationException {
        AppComponentFactory original = delegate;
        return original != null ? original.instantiateService(cl, className, intent)
                : super.instantiateService(cl, className, intent);
    }
}
