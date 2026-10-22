// SPDX-FileCopyrightText: 2026 Trime TV contributors
// SPDX-License-Identifier: GPL-3.0-or-later
package io.github.paxtonpkj.trime.tv.probe;

import android.app.Activity;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputConnectionWrapper;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/** Observes real InputConnection calls. No endpoint can inject or replace editor text. */
public final class MainActivity extends Activity {
    private TextView status;

    private void record(String event, String field, String value) {
        try {
            JSONObject item = new JSONObject();
            item.put("elapsedMs", SystemClock.elapsedRealtime());
            item.put("event", event);
            item.put("field", field);
            item.put("value", value);
            try (FileOutputStream stream = openFileOutput("events.jsonl", MODE_APPEND)) {
                stream.write((item + "\n").getBytes(StandardCharsets.UTF_8));
            }
            if (status != null) status.setText(event + " [" + field + "]: " + value);
        } catch (Exception error) {
            throw new IllegalStateException("Cannot record probe event", error);
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        // Each launch is a separate synthetic-input run, never a general input logger.
        deleteFile("events.jsonl");
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(24, 12, 24, 12);
        TextView title = new TextView(this);
        title.setText("Trime TV / standard EditText / synthetic test data only");
        title.setTextSize(22);
        root.addView(title);
        ProbeEditor first = new ProbeEditor("A", false);
        root.addView(first, new LinearLayout.LayoutParams(-1, 90));
        root.addView(new ProbeEditor("B", true), new LinearLayout.LayoutParams(-1, 120));
        status = new TextView(this);
        status.setTextSize(20);
        root.addView(status);
        setContentView(root);
        first.postDelayed(() -> {
            first.requestFocus();
            ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .showSoftInput(first, InputMethodManager.SHOW_IMPLICIT);
        }, 500);
    }

    private final class ProbeEditor extends EditText {
        private final String field;
        ProbeEditor(String field, boolean multiline) {
            super(MainActivity.this);
            this.field = field;
            setTextSize(24);
            setHint(field + (multiline ? ": multiline" : ": single line / search"));
            setSingleLine(!multiline);
            setInputType(InputType.TYPE_CLASS_TEXT |
                (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
            setImeOptions(EditorInfo.IME_FLAG_NO_FULLSCREEN |
                (multiline ? EditorInfo.IME_ACTION_NONE : EditorInfo.IME_ACTION_SEARCH));
            addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
                public void afterTextChanged(Editable text) { record("text", field, text.toString()); }
                public void onTextChanged(CharSequence text, int start, int before, int count) {}
            });
            setOnFocusChangeListener((view, focused) -> record("focus", field, String.valueOf(focused)));
        }

        @Override public InputConnection onCreateInputConnection(EditorInfo info) {
            InputConnection connection = super.onCreateInputConnection(info);
            record("connection", field, "inputType=" + info.inputType + ",imeOptions=" + info.imeOptions);
            if (connection == null) return null;
            return new InputConnectionWrapper(connection, false) {
                @Override public boolean commitText(CharSequence text, int cursor) {
                    record("commitText", field, text.toString());
                    return super.commitText(text, cursor);
                }
                @Override public boolean setComposingText(CharSequence text, int cursor) {
                    record("setComposingText", field, text.toString());
                    return super.setComposingText(text, cursor);
                }
                @Override public boolean performEditorAction(int action) {
                    record("editorAction", field, String.valueOf(action));
                    return super.performEditorAction(action);
                }
            };
        }
    }
}
