package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.ChagramStrings.tr;

import android.app.Activity;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.InputType;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.BuildVars;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.messenger.TelegramQRCodeWriter;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.InputSerializedData;
import org.telegram.tgnet.OutputSerializedData;
import org.telegram.tgnet.SerializedData;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tgnet.tl.TL_account;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ItemOptions;

import java.util.HashMap;

/**
 * Extra ways to log in: QR code and bot token.
 * The flow follows LoginHelper from entinyGram (https://github.com/entinyGram/android).
 */
public class ChagramLogin {

    private static final int FLAGS = ConnectionsManager.RequestFlagFailOnServerErrors
            | ConnectionsManager.RequestFlagWithoutLogin
            | ConnectionsManager.RequestFlagTryDifferentDc
            | ConnectionsManager.RequestFlagEnableUnauthorized;

    private static ChagramLogin activeQr;

    private final LoginActivity activity;
    private final int account;
    private AlertDialog dialog;
    private ImageView image;
    private Bitmap bitmap;
    private Runnable refresh;
    private int requestId;
    private boolean done;

    private ChagramLogin(LoginActivity activity, int account) {
        this.activity = activity;
        this.account = account;
    }

    static void showMenu(LoginActivity activity, View anchor, int account) {
        ItemOptions.makeOptions(activity, anchor)
                .add(R.drawable.msg_qrcode, tr("تسجيل الدخول برمز QR", "Log in by QR code"), () -> new ChagramLogin(activity, account).showQr())
                .add(R.drawable.msg_bot, tr("تسجيل الدخول بتوكن بوت", "Log in with bot token"), () -> showBotDialog(activity, account))
                .show();
    }

    /** Called when the server reports that the QR code was scanned. */
    public static void onLoginTokenUpdate(int account) {
        AndroidUtilities.runOnUIThread(() -> {
            if (activeQr != null && activeQr.account == account) {
                activeQr.cancelPending();
                activeQr.export();
            }
        });
    }

    private static void showBotDialog(LoginActivity activity, int account) {
        Activity context = activity.getParentActivity();
        if (context == null) return;
        EditText input = new EditText(context);
        input.setHint("123456:ABC-DEF...");
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        input.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        input.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        LinearLayout layout = new LinearLayout(context);
        layout.setPadding(dp(20), 0, dp(20), 0);
        layout.addView(input, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setTitle(tr("توكن البوت", "Bot token"));
        builder.setView(layout);
        builder.setPositiveButton(LocaleController.getString(R.string.OK), (d, which) -> loginBot(activity, account, input.getText().toString().trim()));
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        activity.showDialog(builder.create());
    }

    private static void loginBot(LoginActivity activity, int account, String token) {
        if (token.isEmpty()) return;
        TLObject req = new TLObject() {
            @Override
            public void serializeToStream(OutputSerializedData stream) {
                stream.writeInt32(0x67a3ff2c); // auth.importBotAuthorization
                stream.writeInt32(0); // flags
                stream.writeInt32(BuildVars.APP_ID);
                stream.writeString(BuildVars.APP_HASH);
                stream.writeString(token);
            }

            @Override
            public TLObject deserializeResponse(InputSerializedData stream, int constructor, boolean exception) {
                return TLRPC.auth_Authorization.TLdeserialize(stream, constructor, exception);
            }
        };
        ConnectionsManager.getInstance(account).cleanup(false);
        ConnectionsManager.getInstance(account).sendRequest(req, (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error != null) {
                BulletinFactory.of(activity).showForError(error.text);
            } else if (response instanceof TLRPC.TL_auth_authorization) {
                activity.onAuthSuccess((TLRPC.TL_auth_authorization) response);
            }
        }), FLAGS);
    }

    private void showQr() {
        Activity context = activity.getParentActivity();
        if (context == null) return;
        if (activeQr != null) activeQr.finish();
        activeQr = this;

        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        TextView text = new TextView(context);
        text.setGravity(Gravity.CENTER);
        text.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        text.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        text.setText(tr("من تلجرام على جهازك الآخر: الإعدادات ← الأجهزة ← ربط جهاز، ثم امسح الرمز",
                "In Telegram on your other device: Settings → Devices → Link Desktop Device, then scan this code"));
        layout.addView(text, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        image = new ImageView(context);
        image.setBackgroundColor(0xffffffff);
        image.setPadding(dp(12), dp(12), dp(12), dp(12));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(240), dp(240));
        params.gravity = Gravity.CENTER_HORIZONTAL;
        params.topMargin = dp(20);
        layout.addView(image, params);
        layout.setPadding(dp(16), dp(20), dp(16), dp(8));

        AlertDialog.Builder builder = new AlertDialog.Builder(context);
        builder.setView(layout);
        builder.setNegativeButton(LocaleController.getString(R.string.Cancel), null);
        dialog = builder.create();
        activity.showDialog(dialog, d -> finish());

        ConnectionsManager.getInstance(account).cleanup(false);
        export();
    }

    private void export() {
        if (done) return;
        TLRPC.TL_auth_exportLoginToken req = new TLRPC.TL_auth_exportLoginToken();
        req.api_id = BuildVars.APP_ID;
        req.api_hash = BuildVars.APP_HASH;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            UserConfig config = UserConfig.getInstance(a);
            if (config.isClientActivated()) req.except_ids.add(config.getClientUserId());
        }
        send(req);
    }

    private void send(TLObject req) {
        requestId = ConnectionsManager.getInstance(account).sendRequest(req,
                (response, error) -> AndroidUtilities.runOnUIThread(() -> onResponse(response, error)), FLAGS);
    }

    private void onResponse(TLObject response, TLRPC.TL_error error) {
        if (done) return;
        requestId = 0;
        if (error != null) {
            finish();
            if (error.text != null && error.text.contains("SESSION_PASSWORD_NEEDED")) {
                askPassword();
            } else {
                BulletinFactory.of(activity).showForError(error.text);
            }
        } else if (response instanceof TLRPC.TL_auth_loginToken) {
            TLRPC.TL_auth_loginToken token = (TLRPC.TL_auth_loginToken) response;
            render(token.token);
            int seconds = Math.max(5, token.expires - ConnectionsManager.getInstance(account).getCurrentTime() - 5);
            refresh = () -> {
                refresh = null;
                export();
            };
            AndroidUtilities.runOnUIThread(refresh, seconds * 1000L);
        } else if (response instanceof TLRPC.TL_auth_loginTokenSuccess) {
            finish();
            TLRPC.auth_Authorization authorization = ((TLRPC.TL_auth_loginTokenSuccess) response).authorization;
            if (authorization instanceof TLRPC.TL_auth_authorization) {
                activity.onAuthSuccess((TLRPC.TL_auth_authorization) authorization);
            }
        } else if (response instanceof TLRPC.TL_auth_loginTokenMigrateTo) {
            TLRPC.TL_auth_loginTokenMigrateTo migrate = (TLRPC.TL_auth_loginTokenMigrateTo) response;
            ConnectionsManager.getInstance(account).setDefaultDatacenterId(migrate.dc_id);
            TLRPC.TL_auth_importLoginToken req = new TLRPC.TL_auth_importLoginToken();
            req.token = migrate.token;
            send(req);
        }
    }

    private void render(byte[] token) {
        String link = "tg://login?token=" + Base64.encodeToString(token, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        try {
            HashMap<EncodeHintType, Object> hints = new HashMap<>();
            hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
            hints.put(EncodeHintType.MARGIN, 0);
            bitmap = new TelegramQRCodeWriter().encode(link, 768, 768, hints, bitmap);
            image.setImageBitmap(bitmap);
        } catch (Exception e) {
            FileLog.e(e);
        }
    }

    /** Two-step verification: open the password page. */
    private void askPassword() {
        ConnectionsManager.getInstance(account).sendRequest(new TL_account.getPassword(), (response, error) -> AndroidUtilities.runOnUIThread(() -> {
            if (error != null || !(response instanceof TL_account.Password)) return;
            TL_account.Password password = (TL_account.Password) response;
            if (!TwoStepVerificationActivity.canHandleCurrentPassword(password, true)) {
                AlertsCreator.showUpdateAppAlert(activity.getParentActivity(), LocaleController.getString(R.string.UpdateAppAlert), true);
                return;
            }
            SerializedData data = new SerializedData(password.getObjectSize());
            password.serializeToStream(data);
            Bundle bundle = new Bundle();
            bundle.putString("password", Utilities.bytesToHex(data.toByteArray()));
            activity.setPage(LoginActivity.VIEW_PASSWORD, true, bundle, false);
        }), ConnectionsManager.RequestFlagFailOnServerErrors | ConnectionsManager.RequestFlagWithoutLogin);
    }

    private void cancelPending() {
        if (refresh != null) {
            AndroidUtilities.cancelRunOnUIThread(refresh);
            refresh = null;
        }
        if (requestId != 0) {
            ConnectionsManager.getInstance(account).cancelRequest(requestId, true);
            requestId = 0;
        }
    }

    private void finish() {
        if (done) return;
        done = true;
        if (activeQr == this) activeQr = null;
        cancelPending();
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
    }
}
