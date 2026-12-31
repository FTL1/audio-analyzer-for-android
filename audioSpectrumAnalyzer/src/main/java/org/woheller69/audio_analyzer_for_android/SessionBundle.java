/* Copyright 2026 Clay Lambert / FTL1 fork contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 */

package org.woheller69.audio_analyzer_for_android;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.Charset;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Self-describing session bundle: zip of manifest.json plus CSV tables.
 * Pure enough to unit test the checksum and manifest fields.
 */
public final class SessionBundle {
    private SessionBundle() {}

    public static String sha256Hex(byte[] data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(data);
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format(Locale.US, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String sha256File(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        FileInputStream in = new FileInputStream(f);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        in.close();
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b));
        return sb.toString();
    }

    public static String manifest(String bundleId, String sessionId, String deviceId,
                                  String sensors, double rateHz, double syncUncNs,
                                  String payloadSha) {
        return "{"
                + "\"format\":\"infraharmonic-session-bundle\","
                + "\"version\":1,"
                + "\"bundleId\":\"" + bundleId + "\","
                + "\"sessionId\":\"" + sessionId + "\","
                + "\"deviceId\":\"" + deviceId + "\","
                + "\"sensors\":\"" + sensors + "\","
                + "\"sampleRateHz\":" + rateHz + ","
                + "\"syncUncertaintyNs\":" + syncUncNs + ","
                + "\"payloadSha256\":\"" + payloadSha + "\","
                + "\"appVersion\":\"" + appVersion() + "\""
                + "}";
    }

    private static String appVersion() {
        try {
            return BuildConfig.VERSION_NAME + " (" + BuildConfig.VERSION_CODE + ") "
                    + BuildConfig.GIT_SHA + " " + BuildConfig.BUILD_DATE;
        } catch (Throwable t) {
            return "unknown";
        }
    }

    public static void writeZip(File out, String manifestJson, String channelsCsv,
                                String gnssCsv, String positionsCsv, String chirpsCsv,
                                String familiesCsv) throws Exception {
        ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out));
        put(z, "manifest.json", manifestJson);
        put(z, "channels.csv", channelsCsv);
        put(z, "gnss.csv", gnssCsv);
        put(z, "positions.csv", positionsCsv);
        put(z, "chirps.csv", chirpsCsv);
        put(z, "families.csv", familiesCsv);
        z.close();
    }

    private static void put(ZipOutputStream z, String name, String text) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(text.getBytes(Charset.forName("UTF-8")));
        z.closeEntry();
    }

    public static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }
}
