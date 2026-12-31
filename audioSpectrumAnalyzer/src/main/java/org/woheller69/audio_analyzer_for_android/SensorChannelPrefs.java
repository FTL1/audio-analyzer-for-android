/* Copyright 2026 Clay Lambert / FTL1 fork contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.woheller69.audio_analyzer_for_android;

import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorManager;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import androidx.preference.PreferenceManager;

/**
 * Fusion channel toggles. Existing fusion* preference keys are kept so old
 * settings migrate in place.
 */
final class SensorChannelPrefs {
    static final String MIGRATED = "sensorPickerMigrated";

    static final class Item {
        final String key;
        final String name;
        final int channel;
        final boolean defaultOn;
        final String permission; // mic, camera, or null
        final boolean stub;
        Item(String key, String name, int channel, boolean defaultOn, String permission, boolean stub) {
            this.key = key;
            this.name = name;
            this.channel = channel;
            this.defaultOn = defaultOn;
            this.permission = permission;
            this.stub = stub;
        }
    }

    static final class Group {
        final String title;
        final Item[] items;
        Group(String title, Item[] items) {
            this.title = title;
            this.items = items;
        }
    }

    static Group[] groups() {
        return new Group[] {
                new Group("Microphone", new Item[] {
                        new Item("fusionMic", "Mic L / mono", MultiChannelCapture.CH_MIC, true, "mic", false),
                        new Item("fusionMicR", "Mic R", MultiChannelCapture.CH_MIC_R, false, "mic", false),
                        new Item("fusionMicDiff", "Mic L-R", MultiChannelCapture.CH_MIC_DIFF, false, "mic", false),
                        new Item("fusionUsbMic", "USB audio input", -1, false, "mic", false)
                }),
                new Group("Accelerometer calibrated / linear", axes("fusionA", "Accel",
                        MultiChannelCapture.CH_AX, true, false, true, false)),
                new Group("Accelerometer uncalibrated", axes("fusionUa", "Uncal accel",
                        MultiChannelCapture.CH_UAX, false, false, false, false)),
                new Group("Gyroscope calibrated", axes("fusionG", "Gyro",
                        MultiChannelCapture.CH_GX, false, false, true, false)),
                new Group("Gyroscope uncalibrated", axes("fusionUg", "Uncal gyro",
                        MultiChannelCapture.CH_UGX, false, false, false, false)),
                new Group("Barometer", new Item[] {
                        new Item("fusionBaro", "Barometer", MultiChannelCapture.CH_BARO, true, null, false)
                }),
                new Group("Magnetometer calibrated", axes("fusionM", "Mag",
                        MultiChannelCapture.CH_MX, false, false, false, false)),
                new Group("Magnetometer uncalibrated", axes("fusionUm", "Uncal mag",
                        MultiChannelCapture.CH_UMX, false, false, false, false)),
                new Group("Temperature", new Item[] {
                        new Item("fusionTemp", "Temperature", MultiChannelCapture.CH_TEMP, false, null, false)
                }),
                new Group("Light", new Item[] {
                        new Item("fusionLight", "Light", MultiChannelCapture.CH_LIGHT, false, null, false)
                }),
                new Group("Camera vibration", new Item[] {
                        new Item("fusionCamera", "Camera vibration", MultiChannelCapture.CH_CAMERA, false, "camera", false)
                }),
                new Group("Raspberry Shake", new Item[] {
                        new Item("fusionShake", "Raspberry Shake UDP", MultiChannelCapture.CH_SHAKE, false, null, true)
                })
        };
    }

    private static Item[] axes(String prefix, String label, int base, boolean x, boolean y, boolean z, boolean mag) {
        // Existing keys: fusionAx, fusionGx, fusionMx. Uncal accel used fusionUaz only.
        String[] keys;
        if ("fusionA".equals(prefix)) keys = new String[] {"fusionAx", "fusionAy", "fusionAz", "fusionAmag"};
        else if ("fusionG".equals(prefix)) keys = new String[] {"fusionGx", "fusionGy", "fusionGz", "fusionGmag"};
        else if ("fusionM".equals(prefix)) keys = new String[] {"fusionMx", "fusionMy", "fusionMz", "fusionMmag"};
        else if ("fusionUa".equals(prefix)) keys = new String[] {"fusionUax", "fusionUay", "fusionUaz", "fusionUamag"};
        else if ("fusionUg".equals(prefix)) keys = new String[] {"fusionUgx", "fusionUgy", "fusionUgz", "fusionUgmag"};
        else keys = new String[] {"fusionUmx", "fusionUmy", "fusionUmz", "fusionUmmag"};
        boolean[] def = new boolean[] {x, y, z, mag};
        String[] names = new String[] {label + " X", label + " Y", label + " Z", label + " magnitude"};
        Item[] items = new Item[4];
        for (int i = 0; i < 4; i++) {
            items[i] = new Item(keys[i], names[i], base + i, def[i], null, false);
        }
        return items;
    }

    static void migrate(Context context) {
        SharedPreferences p = PreferenceManager.getDefaultSharedPreferences(context);
        if (p.getBoolean(MIGRATED, false)) return;
        SharedPreferences.Editor e = p.edit();
        for (Group g : groups()) {
            for (Item it : g.items) {
                if (!p.contains(it.key)) {
                    e.putBoolean(it.key, it.defaultOn);
                }
            }
        }
        e.putBoolean(MIGRATED, true);
        e.apply();
    }

    static boolean isOn(SharedPreferences p, Item it) {
        if (it.stub) return false;
        return p.getBoolean(it.key, it.defaultOn);
    }

    static void setOn(SharedPreferences p, Item it, boolean on) {
        if (it.stub) return;
        p.edit().putBoolean(it.key, on).apply();
    }

    static boolean[] loadChannels(SharedPreferences p) {
        migrateFromPrefs(p);
        boolean[] ch = new boolean[MultiChannelCapture.N_CH];
        for (Group g : groups()) {
            for (Item it : g.items) {
                if (it.channel >= 0 && it.channel < ch.length) {
                    ch[it.channel] = isOn(p, it);
                }
            }
        }
        ch[MultiChannelCapture.CH_SHAKE] = false;
        return ch;
    }

    private static void migrateFromPrefs(SharedPreferences p) {
        if (p.getBoolean(MIGRATED, false)) return;
        SharedPreferences.Editor e = p.edit();
        for (Group g : groups()) {
            for (Item it : g.items) {
                if (!p.contains(it.key)) e.putBoolean(it.key, it.defaultOn);
            }
        }
        e.putBoolean(MIGRATED, true);
        e.apply();
    }

    static void applyRecommended(SharedPreferences p) {
        SharedPreferences.Editor e = p.edit();
        for (Group g : groups()) {
            for (Item it : g.items) e.putBoolean(it.key, false);
        }
        e.putBoolean("fusionMic", true);
        e.putBoolean("fusionAz", true);
        e.putBoolean("fusionGz", true);
        e.putBoolean("fusionBaro", true);
        e.putBoolean("fusionMz", true);
        e.apply();
    }

    static void applyAll(Context context, SharedPreferences p, boolean on) {
        SharedPreferences.Editor e = p.edit();
        for (Group g : groups()) {
            for (Item it : g.items) {
                if (it.stub) {
                    e.putBoolean(it.key, false);
                } else if (!on) {
                    e.putBoolean(it.key, false);
                } else {
                    e.putBoolean(it.key, availability(context, it).available);
                }
            }
        }
        e.apply();
    }

    static final class Availability {
        final boolean available;
        final String reason;
        final double maxHz;
        Availability(boolean available, String reason, double maxHz) {
            this.available = available;
            this.reason = reason;
            this.maxHz = maxHz;
        }
    }

    static Availability availability(Context context, Item it) {
        if (it.stub) return new Availability(false, "coming soon", 0);
        SensorManager sm = (SensorManager) context.getSystemService(Context.SENSOR_SERVICE);
        if ("fusionUsbMic".equals(it.key)) {
            boolean usb = hasUsbInput(context);
            return new Availability(usb, usb ? "" : "no USB audio input attached",
                    MultiChannelCapture.highestSupportedRate());
        }
        if (it.channel == MultiChannelCapture.CH_MIC || it.channel == MultiChannelCapture.CH_MIC_R
                || it.channel == MultiChannelCapture.CH_MIC_DIFF) {
            boolean stereo = it.channel != MultiChannelCapture.CH_MIC;
            return new Availability(true, stereo ? "needs stereo capture if the device supports it" : "",
                    MultiChannelCapture.highestSupportedRate());
        }
        if (it.channel == MultiChannelCapture.CH_CAMERA) {
            boolean cam = context.getPackageManager().hasSystemFeature("android.hardware.camera");
            return new Availability(cam, cam ? "" : "no camera", 0);
        }
        if (it.channel == MultiChannelCapture.CH_TEMP) {
            Sensor ambient = sm == null ? null : sm.getDefaultSensor(Sensor.TYPE_AMBIENT_TEMPERATURE);
            if (ambient != null) return sensorAvail(ambient, "");
            return new Availability(true, "battery temperature proxy", 0.2);
        }
        int type = sensorTypeFor(it.channel);
        if (type < 0) return new Availability(true, "", 0);
        Sensor s = sm == null ? null : sm.getDefaultSensor(type);
        if (s == null) return new Availability(false, "not present on this device", 0);
        return sensorAvail(s, "");
    }

    private static Availability sensorAvail(Sensor s, String extra) {
        double hz = s.getMinDelay() > 0 ? 1e6 / s.getMinDelay() : 0;
        return new Availability(true, extra, hz);
    }

    private static int sensorTypeFor(int ch) {
        if (ch >= MultiChannelCapture.CH_AX && ch <= MultiChannelCapture.CH_AMAG) return Sensor.TYPE_ACCELEROMETER;
        if (ch >= MultiChannelCapture.CH_GX && ch <= MultiChannelCapture.CH_GMAG) return Sensor.TYPE_GYROSCOPE;
        if (ch == MultiChannelCapture.CH_BARO) return Sensor.TYPE_PRESSURE;
        if (ch >= MultiChannelCapture.CH_MX && ch <= MultiChannelCapture.CH_MMAG) return Sensor.TYPE_MAGNETIC_FIELD;
        if (ch >= MultiChannelCapture.CH_UAX && ch <= MultiChannelCapture.CH_UAMAG) return Sensor.TYPE_ACCELEROMETER_UNCALIBRATED;
        if (ch >= MultiChannelCapture.CH_UGX && ch <= MultiChannelCapture.CH_UGMAG) return Sensor.TYPE_GYROSCOPE_UNCALIBRATED;
        if (ch == MultiChannelCapture.CH_LIGHT) return Sensor.TYPE_LIGHT;
        if (ch >= MultiChannelCapture.CH_UMX && ch <= MultiChannelCapture.CH_UMMAG) return Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED;
        return -1;
    }

    static boolean hasUsbInput(Context context) {
        if (Build.VERSION.SDK_INT < 23) return false;
        AudioManager am = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (am == null) return false;
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET
                    || t == AudioDeviceInfo.TYPE_USB_ACCESSORY) return true;
        }
        return false;
    }

    static void saveAchieved(Context context, double[] rates) {
        SharedPreferences.Editor e = PreferenceManager.getDefaultSharedPreferences(context).edit();
        for (int i = 0; i < rates.length && i < MultiChannelCapture.NAMES.length; i++) {
            e.putFloat("achieved_" + MultiChannelCapture.NAMES[i], (float) rates[i]);
        }
        e.apply();
    }

    static float achieved(SharedPreferences p, Item it) {
        if (it.channel < 0 || it.channel >= MultiChannelCapture.NAMES.length) return 0;
        return p.getFloat("achieved_" + MultiChannelCapture.NAMES[it.channel], 0f);
    }
}
