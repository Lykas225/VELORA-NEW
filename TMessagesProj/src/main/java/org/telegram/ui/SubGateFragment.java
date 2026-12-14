package org.telegram.ui;

import static org.telegram.messenger.AndroidUtilities.dp;
import static org.telegram.messenger.ChagramStrings.tr;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.chagram.gate.SubGate;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RLottieImageView;

/**
 * A full-screen, back-press-proof gate shown until the account subscribes to the app's channel.
 * Not closable: it replaces the normal chat list until the server confirms membership.
 */
public class SubGateFragment extends BaseFragment {

    private TextView status;
    private View checkButton;
    private View joinButton;
    private boolean checking;

    @Override
    public boolean hasForceLightStatusBar() {
        return false;
    }

    @Override
    public View createView(Context context) {
        fragmentView = new FrameLayout(context) {
            @Override
            public boolean onInterceptTouchEvent(android.view.MotionEvent ev) {
                return super.onInterceptTouchEvent(ev);
            }
        };
        fragmentView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(dp(32), 0, dp(32), 0);

        RLottieImageView icon = new RLottieImageView(context);
        icon.setAutoRepeat(true);
        icon.setAnimation(R.raw.forward, 120, 120);
        icon.playAnimation();
        column.addView(icon, LayoutHelper.createLinear(120, 120, Gravity.CENTER));

        TextView title = new TextView(context);
        title.setText(tr("خطوة أخيرة", "One last step"));
        title.setTextSize(22);
        title.setTypeface(AndroidUtilities.bold());
        title.setGravity(Gravity.CENTER);
        title.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        column.addView(title, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 0, 16, 0, 0));

        status = new TextView(context);
        status.setText(tr("للمتابعة، يرجى الاشتراك في قناة قلعة التقنيات على تلجرام.", "To continue, please subscribe to the Techcsl channel on Telegram."));
        status.setTextSize(15);
        status.setGravity(Gravity.CENTER);
        status.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        column.addView(status, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER, 0, 10, 0, 24));

        joinButton = button(context, tr("فتح القناة", "Open the channel"), true);
        joinButton.setOnClickListener(v -> {
            try {
                Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/" + SubGate.channelUsername()));
                startActivityForResult(intent, 0);
            } catch (Exception ignore) {
            }
        });
        column.addView(joinButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 10, 0, 0));

        checkButton = button(context, tr("تحققت، تابع", "I've joined, continue"), false);
        checkButton.setOnClickListener(v -> runCheck(true));
        column.addView(checkButton, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 48, 0, 0, 10, 0, 0));

        fragmentView.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER));
        return fragmentView;
    }

    private View button(Context context, String text, boolean filled) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(15);
        view.setTypeface(AndroidUtilities.bold());
        if (filled) {
            view.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
            view.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8), Theme.getColor(Theme.key_featuredStickers_addButton), Theme.getColor(Theme.key_featuredStickers_addButtonPressed)));
        } else {
            view.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4));
            view.setBackground(Theme.createSimpleSelectorRoundRectDrawable(dp(8), Theme.getColor(Theme.key_windowBackgroundWhite), Theme.getColor(Theme.key_listSelector)));
        }
        return view;
    }

    @Override
    public void onResume() {
        super.onResume();
        runCheck(false);
    }

    private void runCheck(boolean manual) {
        if (checking) {
            return;
        }
        checking = true;
        if (manual) {
            status.setText(tr("جارٍ التحقق…", "Checking…"));
        }
        SubGate.check(currentAccount, result -> AndroidUtilities.runOnUIThread(() -> {
            checking = false;
            if (!isAdded()) {
                return;
            }
            if (result == SubGate.Status.SUBSCRIBED) {
                finishFragment();
            } else if (manual) {
                status.setText(tr("لم يتم العثور على اشتراكك بعد. انضم ثم اضغط تحققت.", "We can't see your subscription yet. Join, then tap I've joined."));
            }
        }));
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        // Not dismissible: the gate only closes once the server confirms membership.
        return false;
    }

    @Override
    public boolean canBeginSlide() {
        return false;
    }
}
