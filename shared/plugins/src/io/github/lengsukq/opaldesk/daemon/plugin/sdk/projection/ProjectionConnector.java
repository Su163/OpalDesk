package io.github.lengsukq.opaldesk.daemon.plugin.sdk.projection;

import android.content.Context;
import android.hardware.usb.UsbAccessory;
import android.os.ParcelFileDescriptor;
import java.util.Map;

/** Helper entry of a verified projection package. Instances are single use. */
public interface ProjectionConnector extends AutoCloseable {
    enum State { SCANNING, PAIRING, JOINING, AUTHENTICATING, NEGOTIATING, STREAMING, PAUSED, FAILED, CLOSED }
    interface NetworkLease {
        void connected(ProjectionTransport transport);
        default void connectedOn(android.net.Network network, ProjectionTransport transport) { connected(transport); }
        void lost();
    }
    interface Host {
        void joinWifi(String ssid, String passphrase, String bssid, NetworkLease callback);
        void joinDirect(String networkName, String passphrase, String address, int frequency, NetworkLease callback);
        void wiredNetwork(String peer, NetworkLease callback);
        void device(String id, String label);
        void state(State state, String detail);
        /** Called on a worker after peer authentication and PLAY. The caller retains media.
         * Returned socket carries plugin-private controls and session lifetime, never video frames. */
        ParcelFileDescriptor project(int width, int height, int fps, ParcelFileDescriptor media);
        /** Optional session-only density (0 = native host policy). identity is opaque and local to this user. */
        default ParcelFileDescriptor projectConfigured(int width, int height, int fps, int dpi,
                String calibrationKey, ParcelFileDescriptor media) { return project(width, height, fps, media); }
        /** Receiver touch in encoded output pixels; empty consumes event. Absent contact is (-1,-1). */
        default int[] mapReceiverTouch(int action, int x, int y, int x2, int y2) { return new int[]{x,y,x2,y2}; }
        /** Optional raw receiver touch mapping. Null means this SDK extension is not implemented;
         * an empty array intentionally consumes the event. Coordinates are raw receiver pixels,
         * bounded by 0..8191. Zero source dimensions mean unknown. */
        default int[] mapReceiverTouchRaw(int action, int x, int y, int x2, int y2,
                int sourceWidth, int sourceHeight) { return null; }
        /** Optional strictly bounded aggregate diagnostic. No coordinates, identity, or input contents. */
        default void reportReceiverInputDiagnostics(String summary) {}
    }
    int apiVersion();
    void initialize(Context context, Host host, Map<String,String> settings);
    void scan();
    void select(String id);
    void pair(String pin);
    default boolean remembered(String id) { return false; }
    default void forget(String id) {}
    default boolean usesWiredNetwork() { return false; }
    default void wired() { throw new UnsupportedOperationException(); }
    boolean accepts(UsbAccessory accessory);
    void connectUsb(UsbAccessory accessory, ParcelFileDescriptor device);
    @Override void close();
}
