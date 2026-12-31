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

/**
 * TODO: Raspberry Shake UDP datacast ingest.
 *
 * The owner asked for an optional network input that reads a Raspberry Shake
 * UDP datacast stream as extra channels. Full SeedLink/datacast framing,
 * channel naming (EHZ/EHN/EHE), and clock alignment are not implemented in
 * this phase. The preference exists so the port can be stored, but enabling
 * it only shows a TODO notice. Multi-phone sync/triangulation is also on hold.
 */
class RaspberryShakeInput {
    static final String TODO =
            "TODO: Raspberry Shake UDP datacast is not implemented yet. Port is stored only.";

    private final int port;

    RaspberryShakeInput(int port) {
        this.port = port;
    }

    int getPort() {
        return port;
    }

    boolean start() {
        return false;
    }

    void stop() {
    }
}
