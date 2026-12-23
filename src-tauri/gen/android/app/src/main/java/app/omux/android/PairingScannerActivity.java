package app.omux.android;

import android.Manifest;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ContentResolver;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapRegionDecoder;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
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
import com.google.zxing.multi.qrcode.QRCodeMultiReader;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.journeyapps.barcodescanner.CameraPreview;
import com.journeyapps.barcodescanner.DecoratedBarcodeView;
import com.journeyapps.barcodescanner.DefaultDecoderFactory;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class PairingScannerActivity extends ComponentActivity {
    static final String OPEN_PHOTOS = "app.omux.android.OPEN_PAIRING_PHOTOS";
    private final ExecutorService images = Executors.newSingleThreadExecutor();
    private DecoratedBarcodeView scanner;
    private TextView instruction;
    private Button flashlight;
    private Button photos;
    private boolean torch;
    private boolean resumed;
    private boolean feedbackOpen;
    private boolean readingPhoto;
    private boolean openPhotosOnStart;

    private final androidx.activity.result.ActivityResultLauncher<String> cameraPermission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) resumeCamera();
                else instruction.setText("Camera access is off. Choose a QR code from Photos.");
            });
    private final androidx.activity.result.ActivityResultLauncher<PickVisualMediaRequest> photoPicker =
            registerForActivityResult(new ActivityResultContracts.PickVisualMedia(), this::readPhoto);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        openPhotosOnStart = state == null && getIntent().getBooleanExtra(OPEN_PHOTOS, false);
        if (Build.VERSION.SDK_INT < 35) {
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        }
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightStatusBars(false);
        WindowCompat.getInsetsController(getWindow(), getWindow().getDecorView()).setAppearanceLightNavigationBars(false);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        scanner = new DecoratedBarcodeView(this);
        scanner.getViewFinder().setVisibility(View.GONE);
        scanner.getStatusView().setVisibility(View.GONE);
        scanner.setDecoderFactory(new DefaultDecoderFactory(List.of(BarcodeFormat.QR_CODE), null, null, 2));
        scanner.decodeContinuous(result -> {
            if (!readingPhoto) finishWithCode(result.getText());
        });
        root.addView(scanner, new FrameLayout.LayoutParams(-1, -1));
        View frame = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final android.graphics.Path cutout = new android.graphics.Path();
            private final RectF square = new RectF();
            @Override protected void onDraw(Canvas canvas) {
                Rect bounds = scanner.getBarcodeView().getFramingRect();
                if (bounds == null || !scanner.getBarcodeView().isPreviewActive()) return;
                canvas.save();
                square.set(bounds);
                cutout.reset();
                cutout.addRoundRect(square, dp(20), dp(20), android.graphics.Path.Direction.CW);
                canvas.clipOutPath(cutout);
                canvas.drawColor(0x99000000);
                canvas.restore();
                paint.setColor(0xff86e1cf);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(2));
                canvas.drawPath(cutout, paint);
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
        header.addView(button("Close", this::finish), new LinearLayout.LayoutParams(dp(78), -2));
        TextView title = text("Scan QR code", 17);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        if (Build.VERSION.SDK_INT >= 28) title.setAccessibilityHeading(true);
        title.setGravity(Gravity.CENTER);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(48), 1));
        header.addView(new View(this), new LinearLayout.LayoutParams(dp(78), 1));
        header.setBackground(panelBackground());
        controls.addView(header, new LinearLayout.LayoutParams(-1, -2));
        controls.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));

        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.VERTICAL);
        footer.setPadding(dp(16), dp(18), dp(16), dp(10));
        footer.setBackground(panelBackground());
        instruction = text("Center the QR code from Omux → Mobile Access in the frame.", 16);
        instruction.setGravity(Gravity.CENTER);
        instruction.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        footer.addView(instruction, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout actions = new LinearLayout(this);
        flashlight = button("Flashlight", this::toggleFlashlight);
        flashlight.setVisibility(getPackageManager().hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
                ? View.VISIBLE : View.GONE);
        photos = button("Photos", () -> photoPicker.launch(new PickVisualMediaRequest.Builder()
                .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build()));
        actions.addView(flashlight, new LinearLayout.LayoutParams(0, dp(48), 1));
        photos.setText("Choose a QR photo");
        photos.setTextColor(0xff1c1c1e);
        GradientDrawable primary = new GradientDrawable();
        primary.setColor(0xff86e1cf);
        primary.setCornerRadius(dp(24));
        photos.setBackground(primary);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.topMargin = dp(16);
        footer.addView(photos, size);
        actions.addView(button("Feedback", this::showFeedback), new LinearLayout.LayoutParams(0, dp(48), 1));
        footer.addView(actions);
        controls.addView(footer);
        scanner.getBarcodeView().addStateListener(new CameraPreview.StateListener() {
            @Override public void previewSized() { frame.invalidate(); }
            @Override public void previewStarted() { flashlight.setEnabled(true); frame.invalidate(); }
            @Override public void previewStopped() { flashlight.setEnabled(false); frame.invalidate(); }
            @Override public void cameraClosed() {}
            @Override public void cameraError(Exception error) {
                instruction.setText("The camera is unavailable. Choose a QR code from Photos.");
            }
        });
        flashlight.setEnabled(false);
        setContentView(root);
        if (state == null && !openPhotosOnStart && !hasCameraPermission()) cameraPermission.launch(Manifest.permission.CAMERA);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (openPhotosOnStart) {
            openPhotosOnStart = false;
            photos.performClick();
        } else resumeCamera();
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
        if (!validCode(code)) {
            instruction.setText("Use a pairing QR from Mobile Access on your computer.");
            resumeCamera();
            return;
        }
        setResult(RESULT_OK, new Intent(Intents.Scan.ACTION).putExtra(Intents.Scan.RESULT, code));
        finish();
    }

    private void readPhoto(Uri image) {
        if (image == null) {
            resumeCamera();
            return;
        }
        readingPhoto = true;
        pauseCamera();
        photos.setEnabled(false);
        instruction.setText("Checking image for a QR code…");
        images.execute(() -> {
            String code = null;
            try { code = decodePhoto(getContentResolver(), image); }
            catch (IOException | RuntimeException ignored) {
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

    private static boolean validCode(String code) {
        try { Pairing.parse(code.trim()); return true; }
        catch (IllegalArgumentException invalid) { return false; }
    }

    static String decodePhoto(ContentResolver resolver, Uri image) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream source = resolver.openInputStream(image)) {
            BitmapFactory.decodeStream(source, null, options);
        }
        if (options.outWidth < 1 || options.outHeight < 1) throw new IOException("Image could not be read");
        options.inSampleSize = 1;
        while ((long)(options.outWidth / options.inSampleSize) * (options.outHeight / options.inSampleSize) > 5_000_000
                || Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 8192) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap bitmap;
        try (InputStream source = resolver.openInputStream(image)) {
            bitmap = BitmapFactory.decodeStream(source, null, options);
        }
        if (bitmap == null) throw new IOException("Image could not be read");
        String code = decodeBitmap(bitmap);
        if (code != null && validCode(code)) return code;
        return options.inSampleSize > 1 ? decodePhotoRegions(resolver, image, code) : code;
    }

    private static String decodePhotoRegions(ContentResolver resolver, Uri image, String unrelated) throws IOException {
        try (InputStream source = resolver.openInputStream(image)) {
            if (source == null) return unrelated;
            BitmapRegionDecoder decoder = BitmapRegionDecoder.newInstance(source, false);
            if (decoder == null) return unrelated;
            try {
                int width = decoder.getWidth(), height = decoder.getHeight();
                int tileWidth = Math.min(1600, width), tileHeight = Math.min(1600, height);
                int columns = Math.min(4, (width + 1199) / 1200);
                int rows = Math.min(4, (height + 1199) / 1200);
                for (int row = 0; row < rows; row++) {
                    for (int column = 0; column < columns; column++) {
                        if (Thread.currentThread().isInterrupted()) return unrelated;
                        int left = columns == 1 ? 0 : column * (width - tileWidth) / (columns - 1);
                        int top = rows == 1 ? 0 : row * (height - tileHeight) / (rows - 1);
                        Bitmap tile = decoder.decodeRegion(new Rect(left, top, left + tileWidth, top + tileHeight), null);
                        if (tile == null) continue;
                        String found = decodeBitmap(tile);
                        if (found != null && validCode(found)) return found;
                    }
                }
            } finally { decoder.recycle(); }
        } catch (IllegalArgumentException unsupported) {
            // Some providers can supply a bitmap but do not support region decoding.
        }
        return unrelated;
    }

    private static String decodeBitmap(Bitmap bitmap) {
        RGBLuminanceSource luminance;
        try {
            int width = bitmap.getWidth();
            int height = bitmap.getHeight();
            int[] pixels = new int[width * height];
            bitmap.getPixels(pixels, 0, width, 0, 0, width, height);
            if (bitmap.hasAlpha()) {
                for (int i = 0; i < pixels.length; i++) if (Color.alpha(pixels[i]) < 128) pixels[i] = Color.WHITE;
            }
            luminance = new RGBLuminanceSource(width, height, pixels);
        } finally { bitmap.recycle(); }
        return decodePairingCode(luminance);
    }

    static String decodePairingCode(RGBLuminanceSource luminance) {
        var hints = java.util.Collections.singletonMap(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        int side = Math.min(luminance.getWidth(), luminance.getHeight());
        var center = luminance.crop((luminance.getWidth() - side) / 2, (luminance.getHeight() - side) / 2, side, side);
        String unrelated = null;
        for (LuminanceSource area : java.util.Arrays.asList(luminance, center)) {
            for (LuminanceSource source : java.util.Arrays.asList(area, area.invert())) {
                for (var threshold : List.of(new HybridBinarizer(source), new GlobalHistogramBinarizer(source))) {
                    try {
                        var results = new QRCodeMultiReader().decodeMultiple(new BinaryBitmap(threshold), hints);
                        for (var result : results) {
                            if (validCode(result.getText())) return result.getText().trim();
                            unrelated = result.getText();
                        }
                    } catch (ReaderException missed) {
                        // Try the single-code detector when there are too few finder patterns for the multi-reader.
                    }
                    try {
                        String result = new com.google.zxing.qrcode.QRCodeReader()
                                .decode(new BinaryBitmap(threshold), hints).getText();
                        if (validCode(result)) return result.trim();
                        unrelated = result;
                    } catch (ReaderException missed) {
                        // Try the next contrast, crop, or threshold.
                    }
                }
            }
        }
        return unrelated;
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
        background.setColor(0xf21c1c1e);
        background.setCornerRadius(dp(16));
        return background;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
