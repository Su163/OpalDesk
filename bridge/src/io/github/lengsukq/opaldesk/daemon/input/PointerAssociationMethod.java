package io.github.lengsukq.opaldesk.daemon.input;

import io.github.lengsukq.opaldesk.daemon.input.ExternalMouseEventSynthesizer.BoundMouse;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

/** Only an explicitly unsupported operation permits trying a different native association type. */
final class PointerAssociationMethod {
    enum Result { APPLIED, UNSUPPORTED, REFUSED }
    private PointerAssociationMethod() {}

    static Result apply(Object service, Object manager, BoundMouse route, int port) {
        String method;
        switch (route.bindKind) {
            case 1: method = "addUniqueIdAssociationByDescriptor"; break;
            case 2: method = "addUniqueIdAssociationByPort"; break;
            case 3: method = "addUniqueIdAssociation"; break;
            case 4: method = "addPortAssociation"; break;
            default: return Result.REFUSED;
        }
        String key = route.bindKind == 1 ? route.descriptor : route.location;
        for (Object target : new Object[]{service,manager}) {
            if (target == null) continue;
            try {
                Method f = target.getClass().getMethod(method, String.class, route.bindKind == 4 ? int.class : String.class);
                Object answer = f.invoke(target,key,route.bindKind == 4 ? port : route.displayUniqueId);
                return Boolean.FALSE.equals(answer) ? Result.REFUSED : Result.APPLIED;
            } catch (NoSuchMethodException absent) {
                // A different native surface may expose it.
            } catch (InvocationTargetException failed) {
                Throwable cause = failed.getCause();
                if (!(cause instanceof UnsupportedOperationException) && !(cause instanceof AbstractMethodError)
                        && !(cause instanceof NoSuchMethodError)) return Result.REFUSED;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError denied) {
                return Result.REFUSED;
            }
        }
        return Result.UNSUPPORTED;
    }
}
