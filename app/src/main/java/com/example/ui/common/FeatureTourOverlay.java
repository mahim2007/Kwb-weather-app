package com.example.ui.common;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.widget.NestedScrollView;
import androidx.interpolator.view.animation.FastOutSlowInInterpolator;

import com.example.R;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;

import java.util.ArrayList;
import java.util.List;

/**
 * Professional One-Time Interactive Spotlight Coach-Mark Tour Overlay.
 * Highlights live UI elements one-by-one using a hardware-accelerated EVEN_ODD rounded cutout
 * scrim, smooth bounds morphing, auto-scroll into viewport, Next/Skip actions, and strict
 * single-run completion callback.
 */
public class FeatureTourOverlay extends FrameLayout {

    public interface TargetResolver {
        @Nullable View resolve();
    }

    public static class TourStep {
        public final TargetResolver targetResolver;
        public final String title;
        public final String description;

        public TourStep(@NonNull TargetResolver targetResolver,
                        @NonNull String title,
                        @NonNull String description) {
            this.targetResolver = targetResolver;
            this.title = title;
            this.description = description;
        }
    }

    private final List<TourStep> steps = new ArrayList<>();
    private final boolean isBn;
    private final Runnable onFinished;

    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path cutoutPath = new Path();

    private final RectF activeSpot = new RectF();
    private final RectF animStart = new RectF();
    private final RectF animEnd = new RectF();
    private ValueAnimator spotAnimator;

    private int currentIndex = -1;
    private boolean dismissed = false;

    private final MaterialCardView tooltipCard;
    private final TextView tvStepCounter;
    private final LinearLayout dotsContainer;
    private final TextView tvTitle;
    private final TextView tvDesc;
    private final TextView btnSkip;
    private final MaterialButton btnNext;

    private final float dp;

    public FeatureTourOverlay(@NonNull Context context,
                              @NonNull List<TourStep> tourSteps,
                              boolean isBn,
                              @NonNull Runnable onFinished) {
        super(context);
        this.steps.addAll(tourSteps);
        this.isBn = isBn;
        this.onFinished = onFinished;
        this.dp = context.getResources().getDisplayMetrics().density;

        setWillNotDraw(false);
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(true);

        scrimPaint.setColor(Color.parseColor("#BF091326"));
        scrimPaint.setStyle(Paint.Style.FILL);

        int primary = ContextCompat.getColor(context, R.color.md_primary);
        haloPaint.setColor(Color.argb(66, Color.red(primary), Color.green(primary), Color.blue(primary)));
        haloPaint.setStyle(Paint.Style.STROKE);
        haloPaint.setStrokeWidth(7f * dp);

        borderPaint.setColor(Color.argb(235, 255, 255, 255));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(1.8f * dp);

        // Floating Minimal Tooltip Card
        tooltipCard = new MaterialCardView(context);
        tooltipCard.setCardBackgroundColor(ContextCompat.getColor(context, R.color.md_surface));
        tooltipCard.setRadius(22f * dp);
        tooltipCard.setCardElevation(12f * dp);
        tooltipCard.setStrokeColor(ContextCompat.getColor(context, R.color.home_card_stroke));
        tooltipCard.setStrokeWidth(Math.round(1f * dp));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        int padH = Math.round(20f * dp);
        int padV = Math.round(18f * dp);
        content.setPadding(padH, padV, padH, Math.round(14f * dp));

        // Top Row: Step Counter + Dot Progress Indicator
        LinearLayout topRow = new LinearLayout(context);
        topRow.setOrientation(LinearLayout.HORIZONTAL);
        topRow.setGravity(Gravity.CENTER_VERTICAL);

        tvStepCounter = new TextView(context);
        tvStepCounter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
        tvStepCounter.setTypeface(Typeface.DEFAULT_BOLD);
        tvStepCounter.setTextColor(primary);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setCornerRadius(12f * dp);
        pillBg.setColor(ContextCompat.getColor(context, R.color.md_primary_container));
        tvStepCounter.setBackground(pillBg);
        tvStepCounter.setPadding(Math.round(10f * dp), Math.round(4f * dp), Math.round(10f * dp), Math.round(4f * dp));
        topRow.addView(tvStepCounter);

        View spacer = new View(context);
        topRow.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        dotsContainer = new LinearLayout(context);
        dotsContainer.setOrientation(LinearLayout.HORIZONTAL);
        dotsContainer.setGravity(Gravity.CENTER_VERTICAL);
        topRow.addView(dotsContainer);

        content.addView(topRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Title
        tvTitle = new TextView(context);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
        tvTitle.setTypeface(Typeface.DEFAULT_BOLD);
        tvTitle.setTextColor(ContextCompat.getColor(context, R.color.md_on_surface));
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = Math.round(12f * dp);
        content.addView(tvTitle, titleLp);

        // Description
        tvDesc = new TextView(context);
        tvDesc.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tvDesc.setTextColor(ContextCompat.getColor(context, R.color.md_on_surface_variant));
        tvDesc.setLineSpacing(3f * dp, 1f);
        LinearLayout.LayoutParams descLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        descLp.topMargin = Math.round(6f * dp);
        content.addView(tvDesc, descLp);

        // Action Row: Skip + Next
        LinearLayout actions = new LinearLayout(context);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = Math.round(16f * dp);

        btnSkip = new TextView(context);
        btnSkip.setText(isBn ? "এড়িয়ে যান" : "Skip");
        btnSkip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnSkip.setTypeface(Typeface.DEFAULT_BOLD);
        btnSkip.setTextColor(ContextCompat.getColor(context, R.color.md_on_surface_variant));
        btnSkip.setGravity(Gravity.CENTER);
        btnSkip.setMinimumHeight(Math.round(48f * dp));
        btnSkip.setMinimumWidth(Math.round(72f * dp));
        btnSkip.setPadding(Math.round(8f * dp), 0, Math.round(12f * dp), 0);
        btnSkip.setClickable(true);
        btnSkip.setFocusable(true);
        btnSkip.setOnClickListener(v -> finishTour());
        actions.addView(btnSkip);

        View btnSpacer = new View(context);
        actions.addView(btnSpacer, new LinearLayout.LayoutParams(0, 1, 1f));

        btnNext = new MaterialButton(context);
        btnNext.setCornerRadius(Math.round(16f * dp));
        btnNext.setAllCaps(false);
        btnNext.setInsetTop(0);
        btnNext.setInsetBottom(0);
        btnNext.setMinHeight(Math.round(44f * dp));
        btnNext.setPadding(Math.round(22f * dp), 0, Math.round(22f * dp), 0);
        btnNext.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btnNext.setTypeface(Typeface.DEFAULT_BOLD);
        btnNext.setOnClickListener(v -> showNextStep());
        actions.addView(btnNext, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, Math.round(44f * dp)));

        content.addView(actions, actLp);
        tooltipCard.addView(content);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int sideMargin = Math.round(18f * dp);
        cardLp.leftMargin = sideMargin;
        cardLp.rightMargin = sideMargin;
        addView(tooltipCard, cardLp);
    }

    public static FeatureTourOverlay attachAndStart(@NonNull Activity activity,
                                                    @NonNull List<TourStep> steps,
                                                    boolean isBn,
                                                    @NonNull Runnable onFinished) {
        ViewGroup root = activity.findViewById(android.R.id.content);
        if (root == null || steps.isEmpty()) {
            onFinished.run();
            return null;
        }
        FeatureTourOverlay overlay = new FeatureTourOverlay(activity, steps, isBn, onFinished);
        overlay.setAlpha(0f);
        root.addView(overlay, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.animate()
                .alpha(1f)
                .setDuration(240L)
                .setInterpolator(new DecelerateInterpolator())
                .start();
        overlay.post(overlay::showNextStep);
        return overlay;
    }

    public boolean isActive() {
        return !dismissed && getParent() != null;
    }

    public void dismissSilently() {
        finishTour();
    }

    private void showNextStep() {
        if (dismissed) return;
        int next = currentIndex + 1;
        while (next < steps.size()) {
            View target = steps.get(next).targetResolver.resolve();
            if (target != null && target.isShown() && target.getWidth() > 0 && target.getHeight() > 0) {
                currentIndex = next;
                focusTarget(target, steps.get(next));
                return;
            }
            next++;
        }
        finishTour();
    }

    private void focusTarget(@NonNull View target, @NonNull TourStep step) {
        NestedScrollView scrollParent = findEnclosingNestedScrollView(target);
        if (scrollParent != null) {
            int[] targetLoc = new int[2];
            int[] scrollLoc = new int[2];
            target.getLocationOnScreen(targetLoc);
            scrollParent.getLocationOnScreen(scrollLoc);
            int relTop = targetLoc[1] - scrollLoc[1];
            int visibleHeight = scrollParent.getHeight();
            int safeTop = Math.round(28f * dp);
            int safeBottom = visibleHeight - Math.round(140f * dp);

            if (relTop < safeTop || (relTop + target.getHeight()) > safeBottom) {
                int desiredScrollY = Math.max(0, scrollParent.getScrollY() + relTop - Math.round(68f * dp));
                scrollParent.smoothScrollTo(0, desiredScrollY);
                postDelayed(() -> {
                    if (!dismissed) {
                        presentSpotlightAndCard(target, step);
                    }
                }, 260L);
                return;
            }
        }
        presentSpotlightAndCard(target, step);
    }

    private void presentSpotlightAndCard(@NonNull View target, @NonNull TourStep step) {
        int[] overlayLoc = new int[2];
        int[] targetLoc = new int[2];
        getLocationOnScreen(overlayLoc);
        target.getLocationOnScreen(targetLoc);

        float pad = 6f * dp;
        float left = Math.max(4f * dp, targetLoc[0] - overlayLoc[0] - pad);
        float top = Math.max(4f * dp, targetLoc[1] - overlayLoc[1] - pad);
        float right = Math.min(getWidth() - 4f * dp, targetLoc[0] - overlayLoc[0] + target.getWidth() + pad);
        float bottom = Math.min(getHeight() - 4f * dp, targetLoc[1] - overlayLoc[1] + target.getHeight() + pad);

        RectF destination = new RectF(left, top, right, bottom);
        animateSpotlightTo(destination);

        // Update Tooltip Content
        boolean isLast = isLastAvailableStep(currentIndex);
        String counterRaw = (currentIndex + 1) + " / " + steps.size();
        tvStepCounter.setText(isBn ? toBanglaDigits(counterRaw) : counterRaw);
        tvTitle.setText(step.title);
        tvDesc.setText(step.description);
        btnNext.setText(isLast
                ? (isBn ? "শুরু করুন" : "Get Started")
                : (isBn ? "পরবর্তী" : "Next"));
        btnSkip.setVisibility(isLast ? View.INVISIBLE : View.VISIBLE);
        renderDots(currentIndex);

        positionTooltipRelativeTo(destination);
    }

    private boolean isLastAvailableStep(int idx) {
        for (int i = idx + 1; i < steps.size(); i++) {
            View v = steps.get(i).targetResolver.resolve();
            if (v != null && v.isShown() && v.getWidth() > 0 && v.getHeight() > 0) {
                return false;
            }
        }
        return true;
    }

    private void renderDots(int activeIdx) {
        dotsContainer.removeAllViews();
        int primary = ContextCompat.getColor(getContext(), R.color.md_primary);
        int muted = ContextCompat.getColor(getContext(), R.color.md_outline);
        for (int i = 0; i < steps.size(); i++) {
            View dot = new View(getContext());
            boolean active = (i == activeIdx);
            int w = Math.round((active ? 16f : 6f) * dp);
            int h = Math.round(6f * dp);
            GradientDrawable gd = new GradientDrawable();
            gd.setCornerRadius(3f * dp);
            gd.setColor(active ? primary : muted);
            dot.setBackground(gd);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
            if (i > 0) lp.leftMargin = Math.round(4f * dp);
            dotsContainer.addView(dot, lp);
        }
    }

    private void positionTooltipRelativeTo(@NonNull RectF spot) {
        int availableWidth = Math.max(1, getWidth() - Math.round(36f * dp));
        tooltipCard.measure(
                MeasureSpec.makeMeasureSpec(availableWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int cardHeight = tooltipCard.getMeasuredHeight();
        int gap = Math.round(16f * dp);
        int topSafe = Math.round(52f * dp);
        int bottomSafe = getHeight() - Math.round(28f * dp);

        float targetY;
        float spaceBelow = bottomSafe - (spot.bottom + gap);
        float spaceAbove = (spot.top - gap) - topSafe;

        if (spaceBelow >= cardHeight) {
            targetY = spot.bottom + gap;
        } else if (spaceAbove >= cardHeight) {
            targetY = spot.top - gap - cardHeight;
        } else {
            // Fallback: place in whichever half has more breathing room, clamped safely
            targetY = (spaceBelow >= spaceAbove)
                    ? Math.min(bottomSafe - cardHeight, spot.bottom + gap)
                    : Math.max(topSafe, spot.top - gap - cardHeight);
        }
        targetY = Math.max(topSafe, Math.min(targetY, bottomSafe - cardHeight));

        tooltipCard.animate().cancel();
        if (tooltipCard.getAlpha() < 0.1f || currentIndex == 0) {
            tooltipCard.setTranslationY(targetY + 14f * dp);
            tooltipCard.setAlpha(0f);
            tooltipCard.animate()
                    .translationY(targetY)
                    .alpha(1f)
                    .setDuration(240L)
                    .setInterpolator(new FastOutSlowInInterpolator())
                    .start();
        } else {
            tooltipCard.animate()
                    .translationY(targetY)
                    .setDuration(260L)
                    .setInterpolator(new FastOutSlowInInterpolator())
                    .start();
        }
    }

    private void animateSpotlightTo(@NonNull RectF destination) {
        if (spotAnimator != null) {
            spotAnimator.cancel();
        }
        if (activeSpot.isEmpty()) {
            activeSpot.set(destination);
            invalidate();
            return;
        }
        animStart.set(activeSpot);
        animEnd.set(destination);
        spotAnimator = ValueAnimator.ofFloat(0f, 1f);
        spotAnimator.setDuration(300L);
        spotAnimator.setInterpolator(new FastOutSlowInInterpolator());
        spotAnimator.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            activeSpot.set(
                    animStart.left + (animEnd.left - animStart.left) * t,
                    animStart.top + (animEnd.top - animStart.top) * t,
                    animStart.right + (animEnd.right - animStart.right) * t,
                    animStart.bottom + (animEnd.bottom - animStart.bottom) * t
            );
            invalidate();
        });
        spotAnimator.start();
    }

    @Override
    protected void onDraw(@NonNull Canvas canvas) {
        super.onDraw(canvas);
        cutoutPath.reset();
        cutoutPath.setFillType(Path.FillType.EVEN_ODD);
        cutoutPath.addRect(0f, 0f, getWidth(), getHeight(), Path.Direction.CW);

        if (!activeSpot.isEmpty()) {
            float radius = 18f * dp;
            cutoutPath.addRoundRect(activeSpot, radius, radius, Path.Direction.CW);
            canvas.drawPath(cutoutPath, scrimPaint);
            canvas.drawRoundRect(activeSpot, radius, radius, haloPaint);
            canvas.drawRoundRect(activeSpot, radius, radius, borderPaint);
        } else {
            canvas.drawPath(cutoutPath, scrimPaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // Consume all touches outside the tooltip card so users stay focused on the tour
        return true;
    }

    private void finishTour() {
        if (dismissed) return;
        dismissed = true;
        if (spotAnimator != null) spotAnimator.cancel();
        onFinished.run();
        animate()
                .alpha(0f)
                .setDuration(200L)
                .setListener(new AnimatorListenerAdapter() {
                    @Override
                    public void onAnimationEnd(Animator animation) {
                        ViewParent parent = getParent();
                        if (parent instanceof ViewGroup) {
                            ((ViewGroup) parent).removeView(FeatureTourOverlay.this);
                        }
                    }
                })
                .start();
    }

    @Nullable
    private NestedScrollView findEnclosingNestedScrollView(@NonNull View v) {
        ViewParent p = v.getParent();
        while (p != null) {
            if (p instanceof NestedScrollView) {
                return (NestedScrollView) p;
            }
            p = p.getParent();
        }
        return null;
    }

    private static String toBanglaDigits(@NonNull String s) {
        char[] bn = {'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '0' && c <= '9') sb.append(bn[c - '0']);
            else sb.append(c);
        }
        return sb.toString();
    }
}
