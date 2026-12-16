package com.sandbox.probe.identity;

import android.app.Activity;
import android.webkit.WebView;

import com.sandbox.probe.wv.WvRunner;
import com.sandbox.probe.wv.WvStep;

import java.nio.charset.StandardCharsets;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

/**
 * KeyStore attestation 探测（ATTEST 行；2026-12-16）。
 * 真机可生成带 attestation challenge 的 EC 密钥并在证书扩展里拿到 attestation；
 * 容器/虚拟环境可能不可用或链无效（deepseek 调过 hasSystemFeature(app_attest_key)）。
 */
public final class AttestStep implements WvStep {

    private static final String ATTEST_OID = "1.3.6.1.4.1.11129.2.1.17";

    private final Activity act;
    private final WvRunner.Sink sink;

    public AttestStep(Activity act, WvRunner.Sink sink) {
        this.act = act;
        this.sink = sink;
    }

    @Override
    public void run(WebView wv, Runnable next) {
        sink.onLine("ATTEST begin");
        try {
            boolean feature = act.getPackageManager()
                    .hasSystemFeature("android.hardware.keystore.app_attest_key");
            String gen = "ok";
            int chain = -1;
            boolean ext = false;
            String alias = "probe_attest_" + System.currentTimeMillis();
            try {
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                KeyPairGenerator kpg = KeyPairGenerator.getInstance(
                        KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore");
                kpg.initialize(new KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                        .setDigests(KeyProperties.DIGEST_SHA256)
                        .setAttestationChallenge("probe".getBytes(StandardCharsets.UTF_8))
                        .build());
                kpg.generateKeyPair();
                Certificate[] c = ks.getCertificateChain(alias);
                chain = c == null ? 0 : c.length;
                if (c != null && c.length > 0 && c[0] instanceof X509Certificate) {
                    ext = ((X509Certificate) c[0]).getExtensionValue(ATTEST_OID) != null;
                }
                try {
                    ks.deleteEntry(alias);
                } catch (Throwable ignored) {
                }
            } catch (Throwable t) {
                gen = "EX " + t.getClass().getSimpleName();
            }
            sink.onLine("ATTEST feature=" + feature + " gen=" + gen
                    + " chain=" + chain + " attestExt=" + ext);
        } catch (Throwable t) {
            sink.onLine("ATTEST FAIL " + t.getClass().getSimpleName());
        }
        sink.onLine("ATTEST end");
        next.run();
    }
}
