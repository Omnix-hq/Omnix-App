package app.omux.android;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/** Forwards one user-shared document to the private terminal picker. */
public final class TerminalShareActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent share = getIntent();
        Uri file = null;
        if (Intent.ACTION_SEND.equals(share.getAction())) {
            try {
                file = Build.VERSION.SDK_INT >= 33
                        ? share.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                        : share.getParcelableExtra(Intent.EXTRA_STREAM);
            } catch (android.os.BadParcelableException | ClassCastException invalid) {
                // The externally supplied intent didn't include a document URI.
            }
        }
        if (file == null && Intent.ACTION_SEND.equals(share.getAction()) && share.getClipData() != null
                && share.getClipData().getItemCount() == 1) {
            file = share.getClipData().getItemAt(0).getUri();
        }
        if (file == null || !"content".equals(file.getScheme())) {
            Toast.makeText(this, "Share a photo or file to Omux.", Toast.LENGTH_SHORT).show();
        } else {
            Intent choose = new Intent(this, ControlActivity.class)
                    .setAction(ControlActivity.CHOOSE_ATTACHMENT_TERMINAL)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            choose.setClipData(ClipData.newRawUri("Attachment", file));
            try { startActivity(choose); }
            catch (SecurityException accessDenied) {
                Toast.makeText(this, "Omux couldn’t read the shared file.", Toast.LENGTH_SHORT).show();
            }
        }
        finish();
    }
}
