package io.github.lengsukq.opaldesk.daemon.platform;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Reports the result of the existing show-pointer call, never claiming the system drew a cursor. */
final class PointerVisibilityRequest {
    enum Result { SUBMITTED, NO_SERVICE, API_UNAVAILABLE, DENIED, CALL_FAILED }

    private PointerVisibilityRequest() {}

    static Result show(Object inputManager) {
        if (inputManager == null) return Result.NO_SERVICE;
        try {
            Method setter = inputManager.getClass().getMethod("setPointerIconVisible", boolean.class);
            Object response = setter.invoke(inputManager, true);
            return Boolean.FALSE.equals(response) ? Result.CALL_FAILED : Result.SUBMITTED;
        } catch (NoSuchMethodException absent) {
            return Result.API_UNAVAILABLE;
        } catch (InvocationTargetException failed) {
            return failed.getCause() instanceof SecurityException ? Result.DENIED : Result.CALL_FAILED;
        } catch (SecurityException | IllegalAccessException denied) {
            return Result.DENIED;
        } catch (RuntimeException failed) {
            return Result.CALL_FAILED;
        }
    }
}
