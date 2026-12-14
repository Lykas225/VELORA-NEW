package org.telegram.messenger;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;

import java.io.File;
import java.io.FileInputStream;

/** Shows a font file before it is applied: apply to the whole app, share, or close. */
public class FontPreview {

    /** False if the file cannot be shown as a font. */
    public static boolean show(File file, String name, Activity activity, Theme.ResourcesProvider resourcesProvider) {
        if (activity == null) {
            return false;
        }
        Typeface typeface;
        try {
            typeface = Typeface.createFromFile(file);
        } catch (Exception e) {
            FileLog.e(e);
            return false;
        }
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setPadding(AndroidUtilities.dp(24), 0, AndroidUtilities.dp(24), AndroidUtilities.dp(8));
        String[] samples = {"بسم الله الرحمن الرحيم", "أبجد هوز حطي كلمن ٠١٢٣٤٥٦٧٨٩", "The quick brown fox jumps over the lazy dog 0123456789"};
        int[] sizes = {26, 19, 17};
        for (int i = 0; i < samples.length; i++) {
            TextView text = new TextView(activity);
            text.setText(samples[i]);
            text.setTypeface(typeface);
            text.setGravity(Gravity.CENTER);
            text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizes[i]);
            text.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
            text.setPadding(0, AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8));
            layout.addView(text, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(activity, resourcesProvider);
        builder.setTitle(name);
        builder.setView(layout);
        builder.setPositiveButton(ChagramStrings.tr("تطبيق على التطبيق", "Apply to app"), (dialog, which) -> {
            boolean applied = false;
            try {
                applied = AppFont.install(new FileInputStream(file), name);
            } catch (Exception e) {
                FileLog.e(e);
            }
            Toast.makeText(activity, applied ? ChagramStrings.tr("تم تطبيق الخط", "Font applied") : ChagramStrings.tr("تعذر تطبيق الخط", "Could not apply the font"), Toast.LENGTH_SHORT).show();
        });
        builder.setNeutralButton(ChagramStrings.tr("مشاركة", "Share"), (dialog, which) -> {
            try {
                Intent intent = new Intent(Intent.ACTION_SEND);
                intent.setType("font/*");
                intent.putExtra(Intent.EXTRA_STREAM, FileProvider.getUriForFile(activity, ApplicationLoader.getApplicationId() + ".provider", file));
                intent.setFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivity(Intent.createChooser(intent, name));
            } catch (Exception e) {
                FileLog.e(e);
            }
        });
        builder.setNegativeButton(ChagramStrings.tr("إغلاق", "Close"), null);
        builder.show();
        return true;
    }
}
