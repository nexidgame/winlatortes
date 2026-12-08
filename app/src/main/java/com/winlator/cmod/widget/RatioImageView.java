package com.winlator.cmod.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ImageView;

/** ImageView dengan rasio tetap 616:353 (capsule Steam / cover GameHub); tinggi mengikuti lebar. */
public class RatioImageView extends ImageView {
    private static final float RATIO = 616f / 353f;

    public RatioImageView(Context context) {
        super(context);
    }

    public RatioImageView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public RatioImageView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(width, Math.round(width / RATIO));
    }
}
