// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.InputStream;
import java.util.concurrent.atomic.AtomicBoolean;

public final class NativeIntegration extends Instrumentation {
    @Override public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override public void onStart() {
        Bundle output = new Bundle();
        try {
            String debug = check(NativeRuntime.SAMPLE, "Horizon SVC reached HNR");
            String ipc = check(NativeRuntime.IPC_SAMPLE, "en-US");
            String tls = check(NativeRuntime.TLS_SAMPLE, "en-US");
            output.putString("stream", "\n" + debug + "\n" + ipc + "\n" + tls + "\n");
            finish(Activity.RESULT_OK, output);
        } catch (Throwable error) {
            output.putString("stream", "\n" + error + "\n");
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    private String check(String sample, String expected) throws Exception {
        try (InputStream image = getTargetContext().getAssets().open(sample)) {
            NativeRuntime.Result result = NativeRuntime.runBundled(image, new AtomicBoolean(), sample);
            if (result.code != 42 || !expected.equals(result.debugOutput)) {
                throw new AssertionError("Unexpected " + sample + " result: " + result.code + " / " + result.debugOutput);
            }
            return "PASS " + sample + ": " + result.debugOutput + " / "
                + (result.nativeArm64 ? "arm64-native:" : "cpp-interpreter:") + result.code;
        }
    }
}
