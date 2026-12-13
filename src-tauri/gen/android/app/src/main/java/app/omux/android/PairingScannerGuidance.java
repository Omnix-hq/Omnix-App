package app.omux.android;

import java.util.Objects;

public final class PairingScannerGuidance {
    public enum PermissionState {
        GRANTED,
        DENIED,
        PERMANENTLY_DENIED
    }

    public record Guidance(
            String instruction,
            boolean tryAgain,
            boolean openSettings,
            boolean photos
    ) {}

    public static final String INSTRUCTION_GRANTED =
            "Point the camera at the QR code in Mobile Access on your Mac.";
    public static final String INSTRUCTION_DENIED =
            "Camera access is off. Try again, or choose a QR code from Photos.";
    public static final String INSTRUCTION_PERMANENTLY_DENIED =
            "Camera access is off and can't be asked for again here. Open Settings to allow the camera, or choose a QR code from Photos.";
    public static final String INSTRUCTION_UNAVAILABLE =
            "The camera is unavailable. Choose a QR code from Photos.";

    private PairingScannerGuidance() {}

    public static Guidance forState(PermissionState permissionState, boolean cameraAvailable) {
        Objects.requireNonNull(permissionState, "permissionState");
        if (!cameraAvailable) {
            return new Guidance(INSTRUCTION_UNAVAILABLE, false, false, true);
        }
        return switch (permissionState) {
            case GRANTED -> new Guidance(INSTRUCTION_GRANTED, false, false, true);
            case DENIED -> new Guidance(INSTRUCTION_DENIED, true, false, true);
            case PERMANENTLY_DENIED -> new Guidance(INSTRUCTION_PERMANENTLY_DENIED, false, true, true);
        };
    }
}
