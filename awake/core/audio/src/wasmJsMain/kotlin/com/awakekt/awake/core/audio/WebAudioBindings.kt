/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package com.awakekt.awake.core.audio

import kotlin.js.JsAny

internal external interface WebAudioGraph : JsAny {
    val master: JsAny
    val sfx: JsAny
    val music: JsAny
}

internal external interface WebAudioVoice : JsAny {
    val playing: Boolean
}

internal external interface WebMusicStreamHandle : JsAny

@JsFun(
    """
(context, output) => {
    const master = context.createGain(), sfx = context.createGain(), music = context.createGain();
    sfx.connect(master); music.connect(master); master.connect(output);
    return { master, sfx, music };
}
""",
)
internal external fun createAudioGraph(context: JsAny, output: JsAny): WebAudioGraph

@JsFun("(node, value) => { node.gain.value = value; }")
internal external fun setAudioGain(node: JsAny, value: Float)

@JsFun("(graph) => { graph.sfx.disconnect(); graph.music.disconnect(); graph.master.disconnect(); }")
internal external fun disconnectAudioGraph(graph: WebAudioGraph)

@JsFun(
    """
(memory, byteOffset, context, channels, frames, rate) => {
    const buffer = context.createBuffer(channels, frames, rate);
    const totalSamples = frames * channels;
    const inv = 1 / 32768;
    if ((byteOffset & 1) === 0) {
        const pcm = new Int16Array(memory.buffer, byteOffset, totalSamples);
        if (channels === 1) {
            const data = buffer.getChannelData(0);
            for (let i = 0; i < frames; i++) data[i] = pcm[i] * inv;
        } else {
            const left = buffer.getChannelData(0);
            const right = buffer.getChannelData(1);
            for (let i = 0, s = 0; i < frames; i++, s += 2) {
                left[i] = pcm[s] * inv;
                right[i] = pcm[s + 1] * inv;
            }
        }
    } else {
        const view = new DataView(memory.buffer, byteOffset, totalSamples * 2);
        for (let channel = 0; channel < channels; channel++) {
            const data = buffer.getChannelData(channel);
            for (let frame = 0; frame < frames; frame++) {
                data[frame] = view.getInt16((frame * channels + channel) * 2, true) * inv;
            }
        }
    }
    return buffer;
}
""",
)
// Transfers a linear-memory PCM16 slice directly into one AudioBuffer without per-sample interop.
@Suppress("LongParameterList")
internal external fun createPcm16AudioBuffer(
    memory: JsAny,
    byteOffset: Int,
    context: JsAny,
    channels: Int,
    frames: Int,
    rate: Int,
): JsAny

@JsFun(
    """
(context, buffer, bus, volume, pan, loop, onEnded) => {
    const source = context.createBufferSource(), gain = context.createGain();
    source.buffer = buffer; source.loop = loop; gain.gain.value = volume;
    source.connect(gain);
    // Stereo input at center pan (0) is unity through StereoPannerNode;
    // mono input still applies equal-power 1/sqrt(2) gain, so keep the panner.
    const needPanner = pan !== 0 || buffer.numberOfChannels !== 2;
    const panner = needPanner ? context.createStereoPanner() : null;
    if (panner) {
        panner.pan.value = pan;
        gain.connect(panner); panner.connect(bus);
    } else {
        gain.connect(bus);
    }
    const voice = { context, bus, source, gain, panner, playing: true };
    voice.finish = () => {
        if (!voice.playing) return;
        voice.playing = false;
        source.disconnect(); gain.disconnect();
        if (voice.panner) voice.panner.disconnect();
        onEnded();
    };
    source.onended = voice.finish;
    source.start();
    return voice;
}
""",
)
@Suppress("LongParameterList") // The native graph must receive source parameters before start().
internal external fun startAudioVoice(
    context: JsAny,
    buffer: JsAny,
    bus: JsAny,
    volume: Float,
    pan: Float,
    loop: Boolean,
    onEnded: () -> Unit,
): WebAudioVoice

@JsFun(
    """
(voice, volume, pan) => {
    if (!voice.playing) return;
    voice.gain.gain.value = volume;
    if (!voice.panner) {
        if (pan === 0) return;
        const panner = voice.context.createStereoPanner();
        voice.gain.disconnect(voice.bus);
        voice.gain.connect(panner);
        panner.connect(voice.bus);
        voice.panner = panner;
    }
    voice.panner.pan.value = pan;
}
""",
)
internal external fun updateAudioVoice(voice: WebAudioVoice, volume: Float, pan: Float)

@JsFun("(voice) => { if (voice.playing) { voice.source.stop(); voice.finish(); } }")
internal external fun stopAudioVoice(voice: WebAudioVoice)
