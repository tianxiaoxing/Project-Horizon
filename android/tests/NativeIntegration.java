// SPDX-License-Identifier: MIT
package org.hnr.experimental;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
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
            String loader = check(NativeRuntime.LOADER_SAMPLE, "NRO loader and heap ready");
            String imported = checkImport();
            output.putString("stream", "\n" + String.join("\n", debug, ipc, tls, loader, imported) + "\n");
            finish(Activity.RESULT_OK, output);
        } catch (Throwable error) {
            output.putString("stream", "\n" + error + "\n");
            finish(Activity.RESULT_CANCELED, output);
        }
    }

    private String checkImport() throws Exception {
        CatalogProgram program;
        try (InputStream source = getTargetContext().getAssets().open(NativeRuntime.LOADER_SAMPLE)) {
            program = CatalogProgram.load(source);
        }
        if (!program.usesNroBackend()) throw new AssertionError("NRO import did not select the loader");
        ByteArrayOutputStream stored = new ByteArrayOutputStream();
        program.writeImage(stored);
        CatalogProgram reopened = CatalogProgram.load(new ByteArrayInputStream(stored.toByteArray()));
        if (!program.id.equals(reopened.id)) throw new AssertionError("NRO identity changed");
        NativeRuntime.Result result = reopened.runImported(new AtomicBoolean());
        if (result.nativeArm64 || result.code != 42 || !"NRO loader and heap ready".equals(result.debugOutput)) {
            throw new AssertionError("Imported NRO did not run in the interpreter");
        }
        return "PASS imported NRO: reopened exact image / cpp-interpreter:42";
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
