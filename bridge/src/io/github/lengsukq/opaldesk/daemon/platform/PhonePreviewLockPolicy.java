package io.github.lengsukq.opaldesk.daemon.platform;

import java.lang.reflect.Method;

/** Read Android's actual lock state from the window/trust services. No unlock actions or privilege changes.
 * KeyguardManager construction is not reliable in app_process shell contexts, and its public boolean
 * helpers convert RemoteException to false. Here unknown/denied must always mean unavailable. */
public final class PhonePreviewLockPolicy {
    private static volatile Query cached;

    private PhonePreviewLockPolicy() {}

    public static boolean isUnlocked(AndroidServices services) {
        try {
            Query query = cached;
            if (query == null || query.services != services) {
                query = new Query(services);
                cached = query;
            }
            return query.unlocked();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError denied) {
            return false;
        }
    }

    private static final class Query {
        final AndroidServices services;
        final Object trust;
        final Method keyguardLocked, currentUser, deviceLocked;
        final boolean currentUserIsId;

        Query(AndroidServices services) throws ReflectiveOperationException {
            this.services = services;
            Class<?> wm = Class.forName("android.view.IWindowManager");
            Class<?> am = Class.forName("android.app.IActivityManager");
            Class<?> trustClass = Class.forName("android.app.trust.ITrustManager");
            trust = AndroidServices.getServiceInterface("trust", "android.app.trust.ITrustManager$Stub");
            if (services.iWindowManager == null || services.iActivityManager == null || trust == null)
                throw new IllegalStateException("Lock state unavailable");
            keyguardLocked = wm.getMethod("isKeyguardLocked");
            Method getUser;
            boolean returnsId;
            try {
                getUser = am.getMethod("getCurrentUserId");
                returnsId = true;
            } catch (NoSuchMethodException oldApi) {
                getUser = am.getMethod("getCurrentUser");
                returnsId = false;
            }
            currentUser = getUser;
            currentUserIsId = returnsId;
            Method locked;
            try { locked = trustClass.getMethod("isDeviceLocked", int.class, int.class); }
            catch (NoSuchMethodException oldApi) {
                locked = trustClass.getMethod("isDeviceLocked", int.class);
            }
            deviceLocked = locked;
        }

        boolean unlocked() throws ReflectiveOperationException {
            if (!Boolean.FALSE.equals(keyguardLocked.invoke(services.iWindowManager))) return false;
            Object user = currentUser.invoke(services.iActivityManager);
            if (user == null) return false;
            int id = currentUserIsId ? (int) user : user.getClass().getField("id").getInt(user);
            if (id < 0) return false;
            // Physical device ID 0, never a virtual display that reports an independent lock state.
            Object locked = deviceLocked.getParameterCount() == 2
                    ? deviceLocked.invoke(trust, id, 0) : deviceLocked.invoke(trust, id);
            return Boolean.FALSE.equals(locked);
        }
    }
}
