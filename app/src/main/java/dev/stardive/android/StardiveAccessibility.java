package dev.stardive.android;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.Display;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import dev.stardive.core.Action;
import dev.stardive.core.ElementList;
import dev.stardive.core.Observation;
import dev.stardive.core.Phone;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * The Android counterpart of the iCTRL runner: reads the screen through the accessibility tree and
 * a screenshot, and performs touches with gestures. Enabled by the user in Settings; it cannot
 * be switched on by an app.
 */
public final class StardiveAccessibility extends AccessibilityService implements Phone {
    static volatile StardiveAccessibility instance;
    /** Whether screenshots go to the model; off for text-only models. */
    volatile boolean sendImages = true;
    Overlay overlay;
    private float density = 1;

    @Override protected void onServiceConnected() {
        instance = this;
        density = getResources().getDisplayMetrics().density;
        overlay = new Overlay(this);
    }

    @Override public boolean onUnbind(Intent intent) {
        instance = null;
        if (overlay != null) overlay.hide();
        return super.onUnbind(intent);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }
    @Override public void onInterrupt() { }

    // ---- Eyes ----

    @Override public Observation observe(boolean includeImage) throws Exception {
        density = getResources().getDisplayMetrics().density;
        double width = getResources().getDisplayMetrics().widthPixels / density;
        double height = getResources().getDisplayMetrics().heightPixels / density;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        List<Rect> secret = new ArrayList<>();
        List<ElementList.Node> roots = new ArrayList<>();
        String app = "";
        if (root != null) {
            app = String.valueOf(root.getPackageName());
            ElementList.Node n = convert(root, new int[] {0}, 0, secret);
            if (n != null) roots.add(n);
        }
        byte[] jpeg = includeImage && sendImages ? screenshot(width, height, secret) : null;
        return new Observation(jpeg, width, height, ElementList.from(roots, width, height), app, keyboardUp());
    }

    private boolean keyboardUp() {
        for (AccessibilityWindowInfo w : getWindows()) if (w.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return true;
        return false;
    }

    private ElementList.Node convert(AccessibilityNodeInfo info, int[] count, int depth, List<Rect> secret) {
        if (info == null || ++count[0] > 1500 || depth > 60) return null;
        ElementList.Node n = new ElementList.Node();
        Rect r = new Rect();
        info.getBoundsInScreen(r);
        if (info.isPassword() && info.isVisibleToUser()) secret.add(new Rect(r));
        n.x = r.left / density; n.y = r.top / density;
        n.width = r.width() / density; n.height = r.height() / density;
        n.visible = info.isVisibleToUser();
        n.kind = kind(info);
        n.identifier = info.getViewIdResourceName() == null ? "" : info.getViewIdResourceName().replaceFirst("^.*:id/", "");
        CharSequence text = info.isPassword() ? null : info.getText();
        CharSequence description = info.getContentDescription();
        String label = text != null && text.length() > 0 ? text.toString() : description != null ? description.toString() : "";
        if (n.kind.equals("TextField") && info.getHintText() != null && (text == null || text.length() == 0)) label = info.getHintText().toString();
        if (n.kind.equals("SecureTextField") && label.isEmpty() && info.getHintText() != null) label = info.getHintText().toString();
        if ((n.kind.equals("Switch") || n.kind.equals("CheckBox")) && !label.isEmpty()) label += info.isChecked() ? " (on)" : " (off)";
        n.label = label;
        for (int i = 0; i < info.getChildCount(); i++) {
            ElementList.Node child = convert(info.getChild(i), count, depth + 1, secret);
            if (child != null) n.children.add(child);
        }
        return n;
    }

    private static String kind(AccessibilityNodeInfo i) {
        String c = String.valueOf(i.getClassName());
        if (i.isEditable() || c.endsWith("EditText")) return i.isPassword() ? "SecureTextField" : "TextField";
        if (c.endsWith("Switch") || c.endsWith("ToggleButton")) return "Switch";
        if (c.endsWith("CheckBox")) return "CheckBox";
        if (c.endsWith("Button")) return "Button";
        if (c.endsWith("ImageView")) return i.isClickable() ? "Button" : "Image";
        if (i.isClickable() || i.isLongClickable()) return i.getChildCount() > 0 ? "Cell" : "Button";
        if (c.endsWith("TextView")) return "StaticText";
        return "Other";
    }

    /** A JPEG at one pixel per dp, or null when the screen cannot be captured (a secure window). */
    private byte[] screenshot(final double width, final double height, final List<Rect> secret) throws Exception {
        final Object[] box = new Object[1];
        final CountDownLatch done = new CountDownLatch(1);
        Executor direct = new Executor() { @Override public void execute(Runnable r) { r.run(); } };
        takeScreenshot(Display.DEFAULT_DISPLAY, direct, new TakeScreenshotCallback() {
            @Override public void onSuccess(ScreenshotResult result) {
                try {
                    Bitmap hardware = Bitmap.wrapHardwareBuffer(result.getHardwareBuffer(), result.getColorSpace());
                    result.getHardwareBuffer().close();
                    if (hardware != null) {
                        Bitmap soft = hardware.copy(Bitmap.Config.ARGB_8888, true);
                        hardware.recycle();
                        // Password fields are blacked out before the picture leaves the phone.
                        Canvas canvas = new Canvas(soft);
                        Paint black = new Paint();
                        black.setColor(Color.BLACK);
                        for (Rect hidden : secret) canvas.drawRect(hidden, black);
                        Bitmap scaled = Bitmap.createScaledBitmap(soft, (int) Math.round(width), (int) Math.round(height), true);
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        scaled.compress(Bitmap.CompressFormat.JPEG, 50, out);
                        box[0] = out.toByteArray();
                    }
                } catch (RuntimeException ignored) {
                } finally {
                    done.countDown();
                }
            }
            @Override public void onFailure(int errorCode) { done.countDown(); }
        });
        done.await(3, TimeUnit.SECONDS);
        return (byte[]) box[0];
    }

    // ---- Hands ----

    @Override public void perform(Action a, Observation seen) throws Exception {
        switch (a.type) {
            case TAP: case TAP_POINT: performTaps(java.util.Collections.singletonList(a), seen); break;
            case TYPE: type(a.text); break;
            case ENTER: enter(); break;
            case SWIPE: swipe(a.text, seen); break;
            case BACK: global(GLOBAL_ACTION_BACK); break;
            case HOME: global(GLOBAL_ACTION_HOME); break;
            case OPEN: open(a.text); break;
            case WAIT: if (a.seconds > 0) Thread.sleep((long) (Math.min(a.seconds, 60) * 1000)); break;
            default: throw new IllegalArgumentException(a.type + " is not a phone action");
        }
    }

    @Override public void performTaps(List<Action> taps, Observation seen) throws Exception {
        GestureDescription.Builder g = new GestureDescription.Builder();
        int i = 0;
        for (Action t : taps) {
            double[] p = seen.point(t);
            if (p == null) throw new IllegalArgumentException("no such element");
            Path path = new Path();
            path.moveTo((float) (p[0] * density), (float) (p[1] * density));
            g.addStroke(new GestureDescription.StrokeDescription(path, i++ * 90L, 40));
        }
        gesture(g.build());
    }

    private void swipe(String direction, Observation seen) throws Exception {
        float w = (float) (seen.width * density), h = (float) (seen.height * density);
        // The finger moves in the named direction, so "up" reveals what is below.
        float fromX = w / 2, fromY = h * 0.7f, toX = w / 2, toY = h * 0.3f;
        if (direction.equals("down")) { fromY = h * 0.3f; toY = h * 0.7f; }
        else if (direction.equals("left")) { fromX = w * 0.8f; toX = w * 0.2f; fromY = toY = h / 2; }
        else if (direction.equals("right")) { fromX = w * 0.2f; toX = w * 0.8f; fromY = toY = h / 2; }
        Path path = new Path();
        path.moveTo(fromX, fromY);
        path.lineTo(toX, toY);
        gesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(path, 0, 300)).build());
    }

    private void gesture(GestureDescription g) throws Exception {
        final CountDownLatch done = new CountDownLatch(1);
        final boolean[] ok = {false};
        boolean sent = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { ok[0] = true; done.countDown(); }
            @Override public void onCancelled(GestureDescription d) { done.countDown(); }
        }, null);
        if (!sent) throw new Exception("The phone refused the touch");
        if (!done.await(3, TimeUnit.SECONDS) || !ok[0]) throw new Exception("The touch did not complete");
    }

    private void global(int action) throws Exception {
        if (!performGlobalAction(action)) throw new Exception("The phone refused the button press");
    }

    private AccessibilityNodeInfo focusedField() {
        AccessibilityNodeInfo focus = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return focus != null && focus.isEditable() ? focus : null;
    }

    private void type(String text) throws Exception {
        AccessibilityNodeInfo field = focusedField();
        if (field == null) throw new Exception("no text field has focus; tap one first");
        CharSequence current = field.isShowingHintText() ? "" : field.getText();
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, (current == null ? "" : current) + text);
        if (!field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) throw new Exception("the field refused the text");
    }

    private void enter() throws Exception {
        AccessibilityNodeInfo field = focusedField();
        if (field == null || !field.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId()))
            throw new Exception("no focused field accepted the Return key");
    }

    private void open(String name) throws Exception {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        String best = null;
        int rank = 9;
        String wanted = name.toLowerCase(Locale.ROOT).trim();
        for (ResolveInfo r : pm.queryIntentActivities(main, 0)) {
            String label = String.valueOf(r.loadLabel(pm)).toLowerCase(Locale.ROOT);
            int score = label.equals(wanted) ? 0 : label.startsWith(wanted) ? 1 : label.contains(wanted) ? 2 : 9;
            if (score < rank) { rank = score; best = r.activityInfo.packageName; }
        }
        if (best == null) throw new Exception("no app called " + name);
        Intent launch = pm.getLaunchIntentForPackage(best);
        if (launch == null) throw new Exception(name + " cannot be opened");
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(launch);
        // Returns once the app is in front, so there is nothing left to wait out.
        for (int i = 0; i < 20; i++) {
            Thread.sleep(100);
            AccessibilityNodeInfo root = getRootInActiveWindow();
            if (root != null && best.contentEquals(String.valueOf(root.getPackageName()))) { Thread.sleep(150); return; }
        }
    }
}
