// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.paxtonpkj.trime.tv.probe;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.graphics.Rect;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import org.json.JSONArray;
import org.json.JSONObject;

/** Shell-only test helper: Android's stock dump omits the separate IME window.
 * Run via app_process under adb shell, never from the product or probe Activity.
 */
public final class WindowDump {
    private static void collect(AccessibilityNodeInfo node, JSONArray out) throws Exception {
        if (node == null) return;
        try {
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            JSONObject item = new JSONObject();
            item.put("text", node.getText() == null ? "" : node.getText().toString());
            item.put("class", String.valueOf(node.getClassName()));
            item.put("package", String.valueOf(node.getPackageName()));
            item.put("description", node.getContentDescription() == null ? "" : node.getContentDescription().toString());
            item.put("selected", node.isSelected());
            item.put("focused", node.isFocused());
            item.put("bounds", "[" + bounds.left + "," + bounds.top + "][" + bounds.right + "," + bounds.bottom + "]");
            out.put(item);
            for (int i = 0; i < node.getChildCount(); i++) collect(node.getChild(i), out);
        } finally { node.recycle(); }
    }

    public static void main(String[] args) throws Exception {
        HandlerThread thread = new HandlerThread("tv-test-ui");
        thread.start();
        UiAutomation ui = null;
        try {
            Class<?> connection = Class.forName("android.app.IUiAutomationConnection");
            Object binder = Class.forName("android.app.UiAutomationConnection").getConstructor().newInstance();
            ui = (UiAutomation) UiAutomation.class.getConstructor(Looper.class, connection)
                .newInstance(thread.getLooper(), binder);
            // Flag 1 preserves existing accessibility services during this brief observation.
            UiAutomation.class.getMethod("connect", int.class).invoke(ui, 1);
            AccessibilityServiceInfo info = ui.getServiceInfo();
            info.flags |= AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
            ui.setServiceInfo(info);
            Thread.sleep(200);
            JSONArray nodes = new JSONArray();
            for (AccessibilityWindowInfo window : ui.getWindows()) {
                try { collect(window.getRoot(), nodes); } finally { window.recycle(); }
            }
            System.out.println(nodes);
        } finally {
            try {
                if (ui != null) UiAutomation.class.getMethod("disconnect").invoke(ui);
            } finally { thread.quitSafely(); }
        }
    }
}
