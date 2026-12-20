package org.telegram.ui.Components.voip;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.app.Activity;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.PixelFormat;
import android.os.Build;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.AnimationNotificationsLocker;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.UserConfig;
import org.telegram.ui.Components.CubicBezierInterpolator;
import org.telegram.ui.VoIPFragment;
import org.telegram.messenger.voip.OrientationHelper;

public class VoIPWindowView extends FrameLayout {

    Activity activity;
    protected boolean lockOnScreen;
    private boolean portraitLocked = true;

    private AnimationNotificationsLocker notificationsLocker = new AnimationNotificationsLocker();

    VelocityTracker velocityTracker;

    public VoIPWindowView(Activity activity, boolean enterAnimation) {
        super(activity);
        this.activity = activity;
        setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);

        AndroidUtilities.lockOrientation(activity, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        OrientationHelper.cameraRotationDisabled = true;
        if (!enterAnimation) {
            runEnterTransition = true;
        }
    }

    /**
     * Audio calls are held to the ear and stay portrait; a call with video or a screencast has to
     * follow the device, otherwise a landscape screen share is rendered into a portrait window and
     * shrinks to a strip that no amount of tilting can enlarge.
     * <p>
     * Both requests have to be relaxed: the activity's own orientation, and the screen orientation
     * of this window (see {@link #createWindowLayoutParams()}), which is what the display obeys
     * while the call window is attached.
     */
    public void setPortraitLocked(boolean locked) {
        if (portraitLocked == locked) {
            return;
        }
        portraitLocked = locked;
        if (locked) {
            AndroidUtilities.lockOrientation(activity, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        } else {
            AndroidUtilities.unlockOrientation(activity);
        }
        if (getParent() != null) {
            WindowManager wm = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
            WindowManager.LayoutParams params = (WindowManager.LayoutParams) getLayoutParams();
            if (wm != null && params != null) {
                params.screenOrientation = locked ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
                try {
                    wm.updateViewLayout(this, params);
                } catch (Exception e) {
                    FileLog.e(e);
                }
            }
        }
    }

    boolean runEnterTransition;
    boolean finished;

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);

        if (!runEnterTransition) {
            runEnterTransition = true;
            startEnterTransition();
        }
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        return onTouchEvent(ev);
    }

    float startX;
    float startY;
    boolean startDragging;

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (lockOnScreen) {
            return false;
        }
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            startX = event.getX();
            startY = event.getY();

            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }
            velocityTracker.clear();
        } else if (event.getAction() == MotionEvent.ACTION_MOVE) {
            float dx = event.getX() - startX;
            float dy = event.getY() - startY;
            if (!startDragging && Math.abs(dy) > AndroidUtilities.getPixelsInCM(0.4f, true) && Math.abs(dy) / 3 > dx) {
                startY = event.getY();
                dy = 0;
                startDragging = true;
            }
            if (startDragging) {
                if (dy < 0) {
                    dy = 0;
                }
                if (velocityTracker == null) {
                    velocityTracker = VelocityTracker.obtain();
                }
                velocityTracker.addMovement(event);
                setTranslationY(dy);
            }
            return startDragging;
        } else if (event.getAction() == MotionEvent.ACTION_UP || event.getAction() == MotionEvent.ACTION_CANCEL) {
            float y = getTranslationY();
            if (velocityTracker == null) {
                velocityTracker = VelocityTracker.obtain();
            }

            velocityTracker.computeCurrentVelocity(1000);
            float velX = velocityTracker.getXVelocity();
            float velY = velocityTracker.getYVelocity();

            final boolean backAnimation = y < getMeasuredHeight() / 3.0f && (velX < 3500 || velX < velY);
            if (!backAnimation) {
                float distToMove = getMeasuredHeight() - getTranslationY();
                finish(Math.max((int) (200.0f / getMeasuredHeight() * distToMove), 50));
            } else {
                animate().translationY(0).start();
            }
            startDragging = false;
        }
        return false;
    }

    public void finish() {
        finish(330);
    }

    public void finish(long animDuration) {
        if (!finished) {
            finished = true;
            VoIPFragment.clearInstance();

            if (lockOnScreen) {
                try {
                    WindowManager wm = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
                    wm.removeView(VoIPWindowView.this);
                } catch (Exception ignore) {

                }
                // The window is gone, so nothing else will release the portrait request taken in
                // the constructor: without this the activity stays locked to portrait until the
                // process is killed, which is what a call that ends leaves behind.
                AndroidUtilities.unlockOrientation(activity);
                OrientationHelper.cameraRotationDisabled = false;
            } else {
                int account = UserConfig.selectedAccount;
                notificationsLocker.lock();
                animate().translationY(getMeasuredHeight()).alpha(0f).setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        notificationsLocker.unlock();
                        AndroidUtilities.unlockOrientation(activity);
                        if (getParent() != null) {
                            WindowManager wm = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
                            setVisibility(View.GONE);
                            try {
                                wm.removeView(VoIPWindowView.this);
                            } catch (Exception ignore) {

                            }

                            OrientationHelper.cameraRotationDisabled = false;
                        }
                    }
                }).setDuration(animDuration).setInterpolator(CubicBezierInterpolator.DEFAULT).start();
            }
        }
    }

    public void startEnterTransition() {
        if (!lockOnScreen) {
            setTranslationY(getMeasuredHeight());
            setAlpha(0f);
            animate().translationY(0).alpha(1f).setDuration(330).setInterpolator(CubicBezierInterpolator.DEFAULT).start();
        }
    }

    public void setLockOnScreen(boolean lock) {
        lockOnScreen = lock;
    }

    public WindowManager.LayoutParams createWindowLayoutParams() {
        WindowManager.LayoutParams windowLayoutParams = new WindowManager.LayoutParams();
        windowLayoutParams.height = WindowManager.LayoutParams.MATCH_PARENT;
        windowLayoutParams.format = PixelFormat.TRANSPARENT;
        windowLayoutParams.width = WindowManager.LayoutParams.MATCH_PARENT;
        windowLayoutParams.gravity = Gravity.TOP | Gravity.LEFT;
        windowLayoutParams.type = WindowManager.LayoutParams.LAST_APPLICATION_WINDOW;
        windowLayoutParams.screenOrientation = portraitLocked ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;

        AndroidUtilities.applyEdgeToEdgeLayoutParams(windowLayoutParams);
        windowLayoutParams.flags = WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN |
                WindowManager.LayoutParams.FLAG_LAYOUT_INSET_DECOR |
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM |
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS |
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED |
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON |
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        return windowLayoutParams;
    }

    public boolean isLockOnScreen() {
        return lockOnScreen;
    }

    public void requestFullscreen(boolean request) {
        if (request) {
            setSystemUiVisibility(getSystemUiVisibility() | View.SYSTEM_UI_FLAG_FULLSCREEN);
        } else {
            int flags = getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_FULLSCREEN;
            setSystemUiVisibility(flags);
        }

    }

    public void finishImmediate() {
        AndroidUtilities.unlockOrientation(activity);
        OrientationHelper.cameraRotationDisabled = false;
        if (getParent() != null) {
            WindowManager wm = (WindowManager) activity.getSystemService(Context.WINDOW_SERVICE);
            setVisibility(View.GONE);
            wm.removeView(VoIPWindowView.this);
        }
    }
}

