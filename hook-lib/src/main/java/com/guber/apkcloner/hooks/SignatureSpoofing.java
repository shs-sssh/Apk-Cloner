package com.guber.apkcloner.hooks;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.os.Build;
import android.os.Bundle;
import android.os.Parcel;
import android.os.Parcelable;
import android.util.Base64;
import android.util.Log;

import java.lang.reflect.Method;

import top.canyie.pine.Pine;
import top.canyie.pine.callback.MethodHook;

/**
 * Installs a Pine hook on PackageManager.getPackageInfo() that replaces the clone's signing
 * certificates with the original app's signing certificates in the returned PackageInfo.
 */
public class SignatureSpoofing {
    private static final String TAG = "SigSpoof";
    private static final String META_ORIG_PKG = "spoofing.originalPackageName";
    private static final String META_SIGS = "spoofing.originalSignatures";
    private static final String META_SIGNING_INFO = "spoofing.originalSigningInfo";
    private static volatile boolean installed;

    /** Existing provider entry point, retained as a fallback for API levels without AppComponentFactory. */
    public static void install(Context context) {
        if (installed) return;
        try {
            ApplicationInfo info = context.getPackageManager().getApplicationInfo(
                    context.getPackageName(), PackageManager.GET_META_DATA);
            install(info);
        } catch (Throwable t) {
            Log.e(TAG, "Provider signature hook setup failed", t);
        }
    }

    /**
     * Early entry point used by HookAppComponentFactory. It is called before the target
     * Application is instantiated, so failures are logged rather than aborting startup.
     */
    public static synchronized void install(ApplicationInfo appInfo) {
        if (installed || appInfo == null) return;
        try {
            // Ensure Pine is initialized before any target app class is initialized.
            Pine.ensureInitialized();

            Bundle meta = appInfo.metaData;
            if (meta == null) {
                Log.w(TAG, "No manifest meta-data for " + appInfo.packageName);
                return;
            }

            String clonePkg = appInfo.packageName;
            String origPkg = meta.getString(META_ORIG_PKG);
            String sigsB64 = meta.getString(META_SIGS);
            String sigInfoB64 = meta.getString(META_SIGNING_INFO);

            if (clonePkg == null || origPkg == null || sigsB64 == null) {
                Log.w(TAG, "Signature meta-data is incomplete for " + clonePkg);
                return;
            }

            Signature[] origSigs = deserializeSigs(sigsB64);
            if (origSigs == null || origSigs.length == 0) {
                Log.w(TAG, "No original signatures could be decoded");
                return;
            }

            SigningInfo origSigInfo = null;
            if (Build.VERSION.SDK_INT >= 28 && sigInfoB64 != null) {
                origSigInfo = deserializeSigningInfo(sigInfoB64);
            }

            hookGetPackageInfo(clonePkg, origSigs, origSigInfo);
            installed = true;
            Log.i(TAG, "Early hook installed for " + clonePkg + " -> " + origPkg
                    + " (" + origSigs.length + " cert(s))");
        } catch (Throwable t) {
            Log.e(TAG, "Early signature hook install failed", t);
        }
    }

    private static void hookGetPackageInfo(
            final String clonePkg,
            final Signature[] origSigs,
            final SigningInfo origSigInfo) throws Exception {

        Method m1 = Class.forName("android.app.ApplicationPackageManager")
                .getDeclaredMethod("getPackageInfo", String.class, int.class);

        Pine.hook(m1, new MethodHook() {
            @Override
            public void afterCall(Pine.CallFrame f) throws Throwable {
                PackageInfo pi = (PackageInfo) f.getResult();
                if (pi == null || !clonePkg.equals(pi.packageName)) return;
                pi.signatures = origSigs;
                if (Build.VERSION.SDK_INT >= 28 && origSigInfo != null) {
                    pi.signingInfo = origSigInfo;
                }
                Log.d(TAG, "getPackageInfo() intercepted — signatures replaced");
            }
        });

        if (Build.VERSION.SDK_INT >= 33) {
            try {
                Class<?> flagsClass = Class.forName(
                        "android.content.pm.PackageManager$PackageInfoFlags");
                Method m2 = Class.forName("android.app.ApplicationPackageManager")
                        .getDeclaredMethod("getPackageInfo", String.class, flagsClass);

                Pine.hook(m2, new MethodHook() {
                    @Override
                    public void afterCall(Pine.CallFrame f) throws Throwable {
                        PackageInfo pi = (PackageInfo) f.getResult();
                        if (pi == null || !clonePkg.equals(pi.packageName)) return;
                        pi.signatures = origSigs;
                        if (origSigInfo != null) pi.signingInfo = origSigInfo;
                        Log.d(TAG, "getPackageInfo(flags) intercepted — signatures replaced");
                    }
                });
            } catch (Throwable t) {
                Log.w(TAG, "PackageInfoFlags overload unavailable", t);
            }
        }
    }

    private static Signature[] deserializeSigs(String b64) {
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            Parcel p = Parcel.obtain();
            try {
                p.unmarshall(bytes, 0, bytes.length);
                p.setDataPosition(0);
                Parcelable[] arr = p.readParcelableArray(Signature.class.getClassLoader());
                if (arr == null) return null;
                Signature[] out = new Signature[arr.length];
                System.arraycopy(arr, 0, out, 0, arr.length);
                return out;
            } finally {
                p.recycle();
            }
        } catch (Throwable t) {
            Log.e(TAG, "Unable to deserialize original signatures", t);
            return null;
        }
    }

    @SuppressWarnings("NewApi")
    private static SigningInfo deserializeSigningInfo(String b64) {
        if (b64 == null) return null;
        try {
            byte[] bytes = Base64.decode(b64, Base64.DEFAULT);
            Parcel p = Parcel.obtain();
            try {
                p.unmarshall(bytes, 0, bytes.length);
                p.setDataPosition(0);
                return SigningInfo.CREATOR.createFromParcel(p);
            } finally {
                p.recycle();
            }
        } catch (Throwable t) {
            Log.e(TAG, "Unable to deserialize original SigningInfo", t);
            return null;
        }
    }
}
