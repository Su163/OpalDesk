package io.github.lengsukq.opaldesk.daemon.input;

import java.util.HashMap;
import java.util.Map;

/** Synchronous native route changes by default. Deferred/unknown readback tests override explicitly. */
class TestPointerSynthesizer extends ExternalMouseEventSynthesizer {
    private final Map<String,Integer> owners = new HashMap<>();
    TestPointerSynthesizer() { super(null); }
    @Override String bootSession() { return "count:1"; }
    @Override int nextKind(String descriptor, String location, String uid, int port, int after) { return after < 1 ? 1 : 0; }
    @Override Integer associatedOwner(BoundMouse route) { return owners.getOrDefault(route.descriptor,-1); }
    @Override PointerAssociationMethod.Result bindPrepared(BoundMouse route, int port) {
        if (bindSingle(route.descriptor, route.location, route.displayUniqueId, port) != route.bindKind)
            return PointerAssociationMethod.Result.REFUSED;
        owners.put(route.descriptor,route.targetDisplayId);
        return PointerAssociationMethod.Result.APPLIED;
    }
    @Override boolean removePrepared(BoundMouse route) {
        if (!unbindSingle(route)) return false;
        owners.remove(route.descriptor);
        return true;
    }
}
