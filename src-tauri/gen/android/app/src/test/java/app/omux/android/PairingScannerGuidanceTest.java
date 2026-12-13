package app.omux.android;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class PairingScannerGuidanceTest {
    @Test
    public void grantedAndAvailableShowsScanInstructionAndPhotosOnly() {
        PairingScannerGuidance.Guidance guidance =
                PairingScannerGuidance.forState(PairingScannerGuidance.PermissionState.GRANTED, true);

        assertEquals(
                "Point the camera at the QR code in Mobile Access on your Mac.",
                guidance.instruction());
        assertFalse(guidance.tryAgain());
        assertFalse(guidance.openSettings());
        assertTrue(guidance.photos());
    }

    @Test
    public void deniedAndAvailableOffersTryAgainAndPhotos() {
        PairingScannerGuidance.Guidance guidance =
                PairingScannerGuidance.forState(PairingScannerGuidance.PermissionState.DENIED, true);

        assertEquals(
                "Camera access is off. Try again, or choose a QR code from Photos.",
                guidance.instruction());
        assertTrue(guidance.tryAgain());
        assertFalse(guidance.openSettings());
        assertTrue(guidance.photos());
    }

    @Test
    public void permanentlyDeniedAndAvailableOffersOpenSettingsAndPhotos() {
        PairingScannerGuidance.Guidance guidance =
                PairingScannerGuidance.forState(
                        PairingScannerGuidance.PermissionState.PERMANENTLY_DENIED, true);

        assertEquals(
                "Camera access is off and can't be asked for again here. Open Settings to allow the camera, or choose a QR code from Photos.",
                guidance.instruction());
        assertFalse(guidance.tryAgain());
        assertTrue(guidance.openSettings());
        assertTrue(guidance.photos());
    }

    @Test
    public void unavailableCameraOffersPhotosOnlyRegardlessOfPermission() {
        PairingScannerGuidance.Guidance grantedUnavailable =
                PairingScannerGuidance.forState(PairingScannerGuidance.PermissionState.GRANTED, false);
        assertEquals(
                "The camera is unavailable. Choose a QR code from Photos.",
                grantedUnavailable.instruction());
        assertFalse(grantedUnavailable.tryAgain());
        assertFalse(grantedUnavailable.openSettings());
        assertTrue(grantedUnavailable.photos());

        for (PairingScannerGuidance.PermissionState state :
                PairingScannerGuidance.PermissionState.values()) {
            PairingScannerGuidance.Guidance guidance = PairingScannerGuidance.forState(state, false);
            assertEquals(
                    "The camera is unavailable. Choose a QR code from Photos.",
                    guidance.instruction());
            assertFalse(guidance.tryAgain());
            assertFalse(guidance.openSettings());
            assertTrue(guidance.photos());
        }
    }

    @Test
    public void deniedAndPermanentlyDeniedProduceDifferentInstructionsAndActions() {
        PairingScannerGuidance.Guidance denied =
                PairingScannerGuidance.forState(PairingScannerGuidance.PermissionState.DENIED, true);
        PairingScannerGuidance.Guidance permanentlyDenied =
                PairingScannerGuidance.forState(
                        PairingScannerGuidance.PermissionState.PERMANENTLY_DENIED, true);

        assertNotEquals(denied.instruction(), permanentlyDenied.instruction());
        assertNotEquals(denied.tryAgain(), permanentlyDenied.tryAgain());
        assertNotEquals(denied.openSettings(), permanentlyDenied.openSettings());
        assertNotEquals(denied, permanentlyDenied);
    }
}
