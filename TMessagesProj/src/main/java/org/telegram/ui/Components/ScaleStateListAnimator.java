package org.telegram.ui.Components;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.TimeInterpolator;
import android.util.Property;
import android.view.View;
import android.view.animation.OvershootInterpolator;

import org.telegram.chagram.glass.LiquidGlass;
import org.telegram.messenger.AndroidUtilities;

public class ScaleStateListAnimator {

    public static void apply(View view) {
        apply(view, .1f, 1.5f);
    }

    public static void apply(View view, float scale, float tension) {
        if (view == null) {
            return;
        }
        if (LiquidGlass.isAvailable(view.getContext())) {
            applyLiquid(view);
            return;
        }

        AnimatorSet pressedAnimator = new AnimatorSet();
        pressedAnimator.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f - scale),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f - scale)
        );
        pressedAnimator.setDuration(80);

        AnimatorSet defaultAnimator = new AnimatorSet();
        defaultAnimator.playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, 1f),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, 1f)
        );
        defaultAnimator.setInterpolator(new OvershootInterpolator(tension));
        defaultAnimator.setDuration(350);

        StateListAnimator scaleStateListAnimator = new StateListAnimator();

        scaleStateListAnimator.addState(new int[]{android.R.attr.state_pressed}, pressedAnimator);
        scaleStateListAnimator.addState(new int[0], defaultAnimator);

        view.setStateListAnimator(scaleStateListAnimator);
    }

    // CHaGRAM: the press motion of AndroidLiquidGlass (https://github.com/Kyant0/AndroidLiquidGlass, Apache-2.0):
    // the button swells by 4dp on a spring with damping ratio 0.5 and stiffness 300.
    private static final long SPRING_MS = 600;

    private static final TimeInterpolator SPRING = input -> {
        if (input >= 1f) {
            return 1f;
        }
        double damping = 0.5, frequency = Math.sqrt(300), damped = frequency * Math.sqrt(1 - damping * damping);
        double t = input * SPRING_MS / 1000.0;
        return (float) (1 - Math.exp(-damping * frequency * t)
                * (Math.cos(damped * t) + damping * frequency / damped * Math.sin(damped * t)));
    };

    private static final Property<View, Float> PRESS = new Property<View, Float>(Float.class, "liquidPress") {
        @Override
        public Float get(View view) {
            return (view.getScaleY() - 1f) * side(view.getHeight()) / AndroidUtilities.dp(4);
        }

        @Override
        public void set(View view, Float press) {
            view.setScaleX(1f + press * AndroidUtilities.dp(4) / side(Math.max(view.getWidth(), view.getHeight())));
            view.setScaleY(1f + press * AndroidUtilities.dp(4) / side(view.getHeight()));
        }
    };

    private static float side(int size) {
        return Math.max(size, AndroidUtilities.dp(24));
    }

    public static void applyLiquid(View view) {
        StateListAnimator animator = new StateListAnimator();
        animator.addState(new int[]{android.R.attr.state_pressed}, spring(view, 1f));
        animator.addState(new int[0], spring(view, 0f));
        view.setStateListAnimator(animator);
    }

    private static ObjectAnimator spring(View view, float target) {
        ObjectAnimator animator = ObjectAnimator.ofFloat(view, PRESS, target);
        animator.setInterpolator(SPRING);
        animator.setDuration(SPRING_MS);
        return animator;
    }

    public static void reset(View view) {
        view.setStateListAnimator(null);
    }

}
