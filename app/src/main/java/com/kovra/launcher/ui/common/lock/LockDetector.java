/*
 * Copyright (C) 2025 Răzvan Albu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>
 */

package com.kovra.launcher.ui.common.lock;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;

import com.kovra.launcher.BuildConfig;
import com.kovra.launcher.activities.launcher.Launcher;
import com.kovra.launcher.services.AccessibilityService;
import com.kovra.launcher.ui.common.grid.DynamicGridLayout;

public class LockDetector extends DynamicGridLayout {
    public static final String PREFERENCE_ENTRY = "com.kovra.LockDetector.LOCK";
    public static final String LEGACY_ANIMATION = "com.kovra.LockDetector.LEGACY_LOCK_ANIMATION";
    public static final String GESTURES_ENTRY = "com.kovra.LockDetector.GESTURES";

    private final DoubleTapDetector detector;
    private boolean shouldIntercept;

    private boolean twoFingerTracking;
    private boolean twoFingerHandled;
    private float twoFingerStartY;

    public LockDetector(Context context, AttributeSet attrs) {
        super(context, attrs);

        if (!(context instanceof Launcher)) {
            throw new RuntimeException("LockDetector needs the Launcher context. (Is this view used in an activity other than Launcher.java?)");
        }

        detector = new DoubleTapDetector(((Launcher) context));
        shouldIntercept = false;
        setHapticFeedbackEnabled(false);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        shouldIntercept = false;

        if (detector != null && handleTwoFingerSwipe(event)) {
            shouldIntercept = true;
            requestDisallowInterceptTouchEvent(true);

            return true;
        }

        if (detector != null && detector.onTouchEvent(event)) {
            shouldIntercept = true;
            requestDisallowInterceptTouchEvent(true);

            return true;
        }

        return super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        return shouldIntercept || super.onTouchEvent(event);
    }

    // Two finger swipe down: notification shade, two finger swipe up: recents.
    // Needs the accessibility service to be enabled (same as double tap to lock).
    private boolean handleTwoFingerSwipe(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_POINTER_DOWN:
                if (event.getPointerCount() == 2) {
                    twoFingerStartY = (event.getY(0) + event.getY(1)) / 2f;
                    twoFingerTracking = true;
                    twoFingerHandled = false;
                }

                break;
            case MotionEvent.ACTION_MOVE:
                if (twoFingerTracking && !twoFingerHandled && event.getPointerCount() == 2) {
                    float delta = (event.getY(0) + event.getY(1)) / 2f - twoFingerStartY;
                    float threshold = ViewConfiguration.get(getContext()).getScaledTouchSlop() * 6f;

                    if (Math.abs(delta) > threshold) {
                        twoFingerHandled = true;

                        if (detector.gesturesEnabled()) {
                            detector.sendAction(delta > 0 ?
                                    AccessibilityService.NOTIFICATIONS : AccessibilityService.RECENTS);
                        }

                        return true;
                    }
                }

                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                twoFingerTracking = false;
                twoFingerHandled = false;

                break;
            default:
                break;
        }

        return false;
    }

    class DoubleTapDetector {
        private static final long NOT_REGISTERED = -1;

        private final SharedPreferences preferences;
        private final Activity activity;

        private long lastEventTime;

        private DoubleTapDetector(Launcher activity) {
            this.activity = activity;
            this.preferences = activity.getApplicationContext().getSettings();
            this.lastEventTime = NOT_REGISTERED;
        }

        public boolean onTouchEvent(MotionEvent event) {
            if (event.getAction() != MotionEvent.ACTION_DOWN) {
                return false;
            }

            long currentTime = System.currentTimeMillis();

            if (lastEventTime > 0 &&
                    currentTime - lastEventTime < ViewConfiguration.getDoubleTapTimeout()) {
                if (isAccessibilitySettingsOn(activity) &&
                        preferences.getBoolean(PREFERENCE_ENTRY, false)) {

                    if (!preferences.getBoolean(LEGACY_ANIMATION, false)) {
                        getClosingAnimationView()
                                .closeTo(event.getRawX(), event.getRawY(),
                                        () -> sleep(activity));
                    } else {
                        sleep(activity);
                    }

                    lastEventTime = NOT_REGISTERED;
                    return true;
                }

                lastEventTime = NOT_REGISTERED;
                return false;
            }

            lastEventTime = currentTime;
            return false;
        }

        private ClosingAnimationView getClosingAnimationView() {
            View view = LockDetector.this;

            while (view != null) {
                if (view instanceof ClosingAnimationView) {
                    return (ClosingAnimationView) view;
                }

                ViewParent parent = view.getParent();

                if (parent instanceof View) {
                    view = (View) parent;
                } else {
                    view = null;
                }
            }

            throw new RuntimeException("This view must be a child of " +
                    ClosingAnimationView.class.getName());
        }

        private void sleep(Context context) {
            activity.setShowWhenLocked(true);
            sendAction(AccessibilityService.LOCK);
        }

        boolean gesturesEnabled() {
            return isAccessibilitySettingsOn(activity) &&
                    preferences.getBoolean(GESTURES_ENTRY, true);
        }

        void sendAction(int action) {
            AccessibilityManager manager =
                    (AccessibilityManager) activity.getSystemService(Context.ACCESSIBILITY_SERVICE);
            AccessibilityEvent event = AccessibilityEvent.obtain();

            event.setEventType(AccessibilityEvent.TYPE_ANNOUNCEMENT);
            event.setClassName(getClass().getName());
            event.setAction(action);

            manager.sendAccessibilityEvent(event);
        }

        private boolean isAccessibilitySettingsOn(Context context) {
            int accessibilityEnabled = 0;

            final String service = BuildConfig.APPLICATION_ID + "/" +
                    AccessibilityService.class.getCanonicalName();
            try {
                accessibilityEnabled = android.provider.Settings.Secure.getInt(context.getContentResolver(),
                        android.provider.Settings.Secure.ACCESSIBILITY_ENABLED);
            } catch (android.provider.Settings.SettingNotFoundException exception) {
                Log.e("", "Error finding setting, default accessibility to not found: " +
                        exception.getMessage());
            }

            TextUtils.SimpleStringSplitter stringColonSplitter =
                    new TextUtils.SimpleStringSplitter(':');

            if (accessibilityEnabled == 1) {
                String settingValue = android.provider.Settings.Secure.getString(context.getContentResolver(),
                        android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);

                if (settingValue != null) {
                    stringColonSplitter.setString(settingValue);

                    while (stringColonSplitter.hasNext()) {
                        String accessibilityService = stringColonSplitter.next();
                        if (accessibilityService.equalsIgnoreCase(service)) {
                            return true;
                        }
                    }
                }
            }

            return false;
        }
    }
}
