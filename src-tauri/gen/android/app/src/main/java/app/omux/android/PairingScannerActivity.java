package app.omux.android;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.ComponentActivity;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.client.android.Intents;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;
import com.journeyapps.barcodescanner.CameraPreview;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PairingScannerActivity extends ComponentActivity {
    private final ExecutorService images = Executors.newSingleThreadExecutor();
    private DecoratedBarcodeView scanner;
    private TextView instruction;
    private Button flashlight;
    private Button photos;
    private Button tryAgain;
    private Button openSettings;
    private boolean torch;
    private boolean resumed;
    private boolean feedbackOpen;
    private boolean readingPhoto;

    private final androidx.activity.result.ActivityResultLauncher<String> cameraPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) {
                    applyGuidance(PairingScannerGuidance.forState(
                            PairingScannerGuidance.PermissionState.GRANTED, true));
                    resumeCamera();
                } else {
                    PairingScannerGuidance.PermissionState permissionState =
                            shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                                    ? PairingScannerGuidance.PermissionState.DENIED
                                    : PairingScannerGuidance.PermissionState.PERMANENTLY_DENIED;
                    applyGuidance(PairingScannerGuidance.forState(permissionState, true));
                }
            });
    private final androidx.activity.result.ActivityResultLauncher<PickVisualMediaRequest> photoPicker =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), this::readPhoto);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightNavigationBars(false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        scanner = new DecoratedBarcodeView(this);
        scanner.getViewFinder().setVisibility(View.GONE);
        scanner.getStatusView().setVisibility(View.GONE);
        scanner.setDecoderFactory(new DefaultDecoderFactory(List.of(BarcodeFormat.QR_CODE)));
        scanner.decodeContinuous(result -> {
            if (!readingPhoto) finishWithCode(result.getText());
        });
        root.addView(scanner, new FrameLayout.LayoutParams(-1, -1));
        View frame = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                Rect bounds = scanner.getBarcodeView().getFramingRect();
                if (bounds == null || !scanner.getBarcodeView().isPreviewActive()) return;
                canvas.save();
                canvas.clipOutRect(bounds);
                canvas.drawColor(0x66081522);
                canvas.restore();
                paint.setColor(0xffe0ebf8);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2));
                canvas.drawRoundRect(new RectF(bounds), dp(16), dp(16), paint);
            }
        };
        frame.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        root.addView(frame, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout controls = new LinearLayout(this);
        controls.setOrientation(LinearLayout.VERTICAL);
        ViewCompat.setOnApplyWindowInsetsListener(controls, (view, insets) -> {
            var bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left + dp(16), bars.top + dp(10), bars.right + dp(16), bars.bottom + dp(12));
            return insets;
        });
        root.addView(controls, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(button("Close", this::finish));
        TextView title = text("Scan pairing code", 20);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        title.setGravity(Gravity.CENTER);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        header.setBackground(panelBackground());
        controls.addView(header, new LinearLayout.LayoutParams(-1, -2));
        controls.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(8), dp(8), dp(8), dp(4));
        footer.setBackground(panelBackground());
        instruction = text(PairingScannerGuidance.INSTRUCTION_GRANTED, 14);
        instruction.setGravity(Gravity.CENTER);
        instruction.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        footer.addView(instruction, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout actions = new LinearLayout(this);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        flashlight = button("Flashlight", this::toggleFlashlight);
        flashlight.setVisibility(getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
                ? View.VISIBLE : View.GONE);
        photos = button("Photos", () -> photoPicker.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build()));
        tryAgain = button("Try again", () -> cameraPermission.launch(Manifest.permission.CAMERA));
        openSettings = button("Open settings", this::openAppSettings);
        actions.addView(flashlight, new LinearLayout.LayoutParams(0, dp(48), 1));
        actions.addView(photos, new LinearLayout.LayoutParams(0, dp(48), 1));
        actions.addView(tryAgain, new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(openSettings, new LinearLayout.LayoutParams(0, -2, 1));
        actions.addView(button("Feedback", this::showFeedback), new LinearLayout.LayoutParams(0, dp(48), 1));
        footer.addView(actions);
        controls.addView(footer);
        scanner.getBarcodeView().addStateListener(new CameraPreview.StateListener() {
            @Override public void previewSized() { frame.invalidate(); }
            @Override public void previewStarted() { flashlight.setEnabled(true); frame.invalidate(); }
            @Override public void previewStopped() { flashlight.setEnabled(false); frame.invalidate(); }
            @Override public void cameraClosed() {}
            @Override public void cameraError(Exception error) {
                PairingScannerGuidance.PermissionState permissionState = hasCameraPermission()
                        ? PairingScannerGuidance.PermissionState.GRANTED
                        : shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
                                ? PairingScannerGuidance.PermissionState.DENIED
                                : PairingScannerGuidance.PermissionState.PERMANENTLY_DENIED;
                applyGuidance(PairingScannerGuidance.forState(permissionState, false));
            }
        });
        flashlight.setEnabled(false);
        applyGuidance(PairingScannerGuidance.forState(PairingScannerGuidance.PermissionState.GRANTED, true));
        setContentView(root);
        if (state == null && !hasCameraPermission()) cameraPermission.launch(Manifest.permission.CAMERA);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (hasCameraPermission()
                && (tryAgain.getVisibility() == View.VISIBLE || openSettings.getVisibility() == View.VISIBLE)) {
            applyGuidance(PairingScannerGuidance.forState(
                    PairingScannerGuidance.PermissionState.GRANTED, true));
        }
        resumeCamera();
    }

    @Override protected void onPause() {
        resumed = false;
        pauseCamera();
        super.onPause();
    }

    @Override protected void onDestroy() {
        images.shutdownNow();
        super.onDestroy();
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    private void applyGuidance(PairingScannerGuidance.Guidance guidance) {
        instruction.setText(guidance.instruction());
        tryAgain.setVisibility(guidance.tryAgain() ? View.VISIBLE : View.GONE);
        openSettings.setVisibility(guidance.openSettings() ? View.VISIBLE : View.GONE);
        photos.setVisibility(guidance.photos() ? View.VISIBLE : View.GONE);
    }

    private void openAppSettings() {
        Intent settings = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", getPackageName(), null));
        try { startActivity(settings); }
        catch (ActivityNotFoundException ignored) {
            // Keep the visible guidance if the device has no app settings screen.
        }
    }

    private void resumeCamera() {
        if (resumed && !isFinishing() && !feedbackOpen && !readingPhoto && hasCameraPermission()) scanner.resume();
    }

    private void pauseCamera() {
        if (torch) {
            torch = false;
            scanner.setTorchOff();
            flashlight.setText("Flashlight");
            flashlight.setContentDescription(null);
        }
        scanner.pause();
    }

    private void toggleFlashlight() {
        torch = !torch;
        if (torch) scanner.setTorchOn();
        else scanner.setTorchOff();
        flashlight.setText(torch ? "Light on" : "Flashlight");
        flashlight.setContentDescription(torch ? "Turn flashlight off" : "Turn flashlight on");
    }

    private void finishWithCode(String code) {
        if (isFinishing() || feedbackOpen) return;
        setResult(RESULT_OK, new Intent(Intents.Scan.ACTION).putExtra(Intents.Scan.RESULT, code));
        finish();
    }

    private void readPhoto(Uri image) {
        if (image == null) return;
        readingPhoto = true;
        pauseCamera();
        photos.setEnabled(false);
        instruction.setText("Checking image for a QR code…");
        images.execute(() -> {
            String code = null;
            try { code = decodePhoto(image); }
            catch (IOException | ReaderException | RuntimeException ignored) {
                // A photo can be unavailable or simply have no QR code.
            }
            String result = code;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                readingPhoto = false;
                photos.setEnabled(true);
                if (result != null) finishWithCode(result);
                else {
                    instruction.setText("No QR code found. Try a clearer picture or scan it with the camera.");
                    resumeCamera();
                }
            });
        });
    }

    private String decodePhoto(Uri image) throws IOException, ReaderException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream source = getContentResolver().openInputStream(image)) {
            BitmapFactory.decodeStream(source, null, options);
        }
        if (options.outWidth < 1 || options.outHeight < 1) throw new IOException("Image could not be read");
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 2048) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap;
        try (InputStream source = getContentResolver().openInputStream(image)) {
            bitmap = BitmapFactory.decodeStream(source, null, options);
        }
        if (bitmap == null) throw new IOException("Image could not be read");
        RGBLuminanceSource luminance;
        try {
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            int[] pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            luminance = new RGBLuminanceSource(width, height, pixels);
        } finally {
            bitmap.recycle();
        }
        try {
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(luminance))).getText();
        } catch (ReaderException ignored) {
            return new QRCodeReader().decode(new BinaryBitmap(new HybridBinarizer(luminance.invert()))).getText();
        }
    }

    private void showFeedback() {
        feedbackOpen = true;
        pauseCamera();
        EditText details = new EditText(this);
        details.setHint("What happened?");
        details.setMinLines(3);
        details.setFilters(new android.text.InputFilter[] { new android.text.InputFilter.LengthFilter(1200) });
        LinearLayout form = new LinearLayout(this);
        form.setPadding(dp(20), 0, dp(20), 0);
        form.addView(details, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Scanner feedback")
                .setMessage("Continue to GitHub to review and submit your report.")
                .setView(form)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Continue to GitHub", (popup, which) -> {
                    Uri draft = Uri.parse("https://github.com/Omnix-hq/omux/issues/new").buildUpon()
                            .appendQueryParameter("title", "Android pairing scanner feedback")
                            .appendQueryParameter("body", details.getText().toString().trim())
                            .build();
                    try { startActivity(new Intent(Intent.ACTION_VIEW, draft)); }
                    catch (ActivityNotFoundException error) {
                        instruction.setText("Open the Omux repository in a browser to send feedback.");
                    }
                }).create();
        dialog.setOnDismissListener(popup -> {
            feedbackOpen = false;
            resumeCamera();
        });
        dialog.show();
    }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(0xfff2f6fb);
        return view;
    }

    private Button button(String title, Runnable action) {
        Button button = new Button(this, null, android.R.attr.borderlessButtonStyle);
        button.setAllCaps(false);
        button.setText(title);
        button.setTextColor(0xfff2f6fb);
        button.setMinHeight(dp(48));
        button.setOnClickListener(view -> action.run());
        return button;
    }

    private GradientDrawable panelBackground() {
        GradientDrawable background = new GradientDrawable();
        background.setColor(0xf019293a);
        background.setCornerRadius(dp(16));
        return background;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
