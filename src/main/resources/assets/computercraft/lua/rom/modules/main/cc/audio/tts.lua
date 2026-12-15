-- SPDX-FileCopyrightText: 2026 The Computercraft-Legacy Developers
--
-- SPDX-License-Identifier: MPL-2.0

--[[- Text-to-speech helper for the speaker peripheral ("Option A").

The ComputerCraft speaker can only ingest **raw signed 8-bit PCM** (via
`speaker.playAudio`) or DFPWM (via [`cc.audio.dfpwm`]). Text-to-speech services
return compressed audio (MP3/Opus), which this stack cannot decode in-game.

This module therefore talks to an **external transcoding endpoint** that:

1. accepts the text as an HTTP `GET` query parameter,
2. calls a TTS provider, and
3. returns audio in one of the speaker-ready formats below.

Supported formats (in order of compatibility):
- `pcm_u8`: Unsigned 8-bit PCM (default). Universal support, works with any ffmpeg.
- `pcm_s8`: Signed 8-bit PCM. Works with any ffmpeg.
- `dfpwm`: DFPWM codec. Only if the transcoder's DFPWM encoder is compatible
  with the CC decoder; some ffmpeg builds produce incompatible output, so use
  `pcm_u8` if you see silence with DFPWM.

See `docs/SPEAKER_TTS.md` for the endpoint contract and a reference
implementation.

@module cc.audio.tts
@usage Speak a phrase through the nearest speaker.

    local tts = require "cc.audio.tts"
    tts.endpoint = "http://my-tts.example/say"

    local speaker = peripheral.find("speaker")
    assert(tts.speak(speaker, "Hello from ComputerCraft"))
]]

local expect = require "cc.expect"
local expect = expect.expect

local dfpwm = require "cc.audio.dfpwm"

-- The speaker accepts at most 128*1024 samples per playAudio call. One DFPWM
-- byte expands to 8 PCM samples, so 16*1024 DFPWM bytes decode to exactly the
-- maximum-sized buffer.
local MAX_SAMPLES   = 128 * 1024
local DFPWM_CHUNK   = 16 * 1024
local SPEAKER_WAIT  = 5
local SUPPORTED     = { dfpwm = true, pcm_u8 = true, pcm_s8 = true }

local tts = {}

--- The default transcoder endpoint. May be overridden per-call via `opts.endpoint`.
-- @field endpoint
tts.endpoint = nil
--- Enable debug prints from the module. When true the module prints progress
--- and error messages to the current computer's stdout to aid debugging.
-- @field debug
tts.debug = false
--- Default HTTP request timeout in seconds.
-- Used when `opts.timeout` is not supplied to [`speak`].
-- @field timeout
tts.timeout = 60
--- Number of signed-8 PCM samples to send to `speaker.playAudio` at once.
-- If a server or client drops large bursts this can be reduced to avoid
-- packet/line buffer overflow. Defaults to nil (no splitting). Set to e.g.
-- 4096 to send smaller chunks.
-- @field play_chunk_samples
tts.play_chunk_samples = 4096
--- Optional small sleep (seconds) between playAudio() chunks when splitting.
-- Useful to smooth bursts; default nil (no sleep). Typical values: 0.01.
-- @field play_inter_chunk_sleep
tts.play_inter_chunk_sleep = nil

--- Wait for the speaker to accept more audio, with a bound so a detached or
--- stuck speaker cannot wedge the program forever.
local function wait_for_speaker()
    local timer = os.startTimer(SPEAKER_WAIT)
    while true do
        local event, param = os.pullEvent()
        if event == "speaker_audio_empty" then
            pcall(os.cancelTimer, timer)
            return true
        elseif event == "timer" and param == timer then
            return false
        elseif event == "terminate" then
            error("Terminated", 0)
        end
    end
end

-- ── Pure helpers (no I/O — safe to unit test) ────────────────────────────────

--- Percent-encode a string for use in a URL query (RFC 3986 unreserved set).
-- @tparam string str The value to encode.
-- @treturn string The percent-encoded value.
local function url_encode(str)
    return (str:gsub("[^%w%-_%.~]", function(c)
        return string.format("%%%02X", string.byte(c))
    end))
end

--- Append a `key=value` pair to a URL, choosing `?` or `&` automatically.
local function append_query(url, key, value)
    local sep = url:find("?", 1, true) and "&" or "?"
    return url .. sep .. key .. "=" .. url_encode(value)
end

--- Build the transcoder request URL for some text.
--
-- @tparam string text The text to synthesise.
-- @tparam[opt] table opts Options: `endpoint`, `lang`, `voice`, `format`,
--   `speed`, `sentence_silence`, and `speaker`.
--   - `format`: One of `"pcm_u8"` (default), `"pcm_s8"`, or `"dfpwm"`.
--   - `speed`: Speaking speed, e.g. `0.5` to `2.0`.
--   - `sentence_silence`: Seconds of silence between sentences, `0` to `2`.
--   - `speaker`: Provider-specific speaker id or name (string or number).
-- @treturn string The fully-formed request URL.
local function build_url(text, opts)
    expect(1, text, "string")
    opts = opts or {}
    expect(2, opts, "table")

    local endpoint = opts.endpoint or tts.endpoint
    if type(endpoint) ~= "string" then
        error("No transcoder endpoint configured (set tts.endpoint or opts.endpoint)", 2)
    end

    local format = opts.format or "pcm_u8"
    if not SUPPORTED[format] then
        error("Unsupported format '" .. tostring(format) .. "'", 2)
    end

    local url = append_query(endpoint, "text", text)
    url = append_query(url, "lang", opts.lang or "en")
    url = append_query(url, "format", format)
    if opts.voice ~= nil then
        expect(2, opts.voice, "string")
        url = append_query(url, "voice", opts.voice)
    end
    if opts.speed ~= nil then
        expect(2, opts.speed, "number")
        url = append_query(url, "speed", tostring(opts.speed))
    end
    if opts.sentence_silence ~= nil then
        expect(2, opts.sentence_silence, "number")
        url = append_query(url, "sentence_silence", tostring(opts.sentence_silence))
    end
    if opts.speaker ~= nil then
        if type(opts.speaker) ~= "string" and type(opts.speaker) ~= "number" then
            error("opts.speaker must be a string or number", 2)
        end
        url = append_query(url, "speaker", tostring(opts.speaker))
    end
    return url
end

--- Convert a binary PCM string into a signed-8-bit sample table.
--
-- @tparam string str   Raw PCM bytes.
-- @tparam string format Either `"pcm_u8"` (unsigned 0..255) or `"pcm_s8"`
-- (signed two's-complement).
-- @treturn {number...} Signed 8-bit samples in `[-128, 127]`.
local function pcm_samples(str, format)
    expect(1, str, "string")
    local out = {}
    if format == "pcm_u8" then
        for i = 1, #str do out[i] = string.byte(str, i) - 128 end
    elseif format == "pcm_s8" then
        for i = 1, #str do
            local b = string.byte(str, i)
            out[i] = b < 128 and b or b - 256
        end
    else
        error("Unsupported PCM format '" .. tostring(format) .. "'", 2)
    end
    return out
end

-- ── Streaming (requires `http`, `speaker`, and the event loop) ───────────────

--- Stream an already-open HTTP response handle to a speaker.
--
-- Honours `speaker.playAudio` back-pressure by waiting on `speaker_audio_empty`.
-- Does **not** close the handle — callers own its lifetime.
--
-- @tparam table speaker A wrapped speaker peripheral.
-- @tparam table handle  An open `http` response handle (must support `read`).
-- @tparam[opt] table opts Options: `format`, `volume`, `chunk_size`.
-- @treturn[1] true On success.
-- @treturn[2] nil On failure.
-- @treturn[2] string An error message.
local function stream(speaker, handle, opts)
    expect(1, speaker, "table")
    expect(2, handle, "table")
    opts = opts or {}
    expect(3, opts, "table")

    if type(speaker.playAudio) ~= "function" then
        return nil, "speaker does not support playAudio"
    end
    if type(handle.read) ~= "function" then
        return nil, "invalid HTTP response handle"
    end

    local format = opts.format or "pcm_u8"
    if not SUPPORTED[format] then
        return nil, "Unsupported format '" .. tostring(format) .. "'"
    end
    local volume = opts.volume
    if volume ~= nil and (type(volume) ~= "number" or volume < 0 or volume > 3) then
        return nil, "volume must be a number between 0 and 3"
    end

    local read_size, decoder
    if format == "dfpwm" then
        read_size = math.max(1, math.min(opts.chunk_size or DFPWM_CHUNK, DFPWM_CHUNK))
        decoder = dfpwm.make_decoder()
    else
        -- pcm_u8 or pcm_s8: stream in reasonable chunks (not too large)
        read_size = math.max(1, math.min(opts.chunk_size or MAX_SAMPLES, MAX_SAMPLES))
    end

    local total_bytes = 0
    local total_samples = 0
    while true do
        if tts.debug then print("tts: reading chunk (size=", read_size, ")") end
        local ok_read, chunk = pcall(function() return handle.read(read_size) end)
        if not ok_read then return nil, chunk end

        if not chunk or #chunk == 0 then
            -- Treat an empty read as EOF. With chunked playAudio this is reliable
            -- and avoids long retry loops that previously masked audio dispatch
            -- pacing issues.
            if tts.debug then
                print(string.format("tts: EOF — total_bytes=%d total_samples=%d (~%.2fs at 48kHz)",
                    total_bytes, total_samples, total_samples / 48000))
            end
            break
        else
            total_bytes = total_bytes + #chunk

            local samples
            if tts.debug then print("tts: got chunk bytes=", #chunk) end
            if format == "dfpwm" then
                local ok_decode, decoded = pcall(decoder, { string.byte(chunk, 1, #chunk) })
                if not ok_decode then return nil, decoded end
                samples = decoded
            else
                samples = pcm_samples(chunk, format)
            end

            total_samples = total_samples + #samples
            if tts.debug then
                print("tts: decoded samples=", #samples)
                -- compute basic stats (min, max, non-zero count, first samples)
                local mn, mx, nz, sa = 32767, -32768, 0, 0
                local first = {}
                for i = 1, #samples do
                    local v = samples[i]
                    if v < mn then mn = v end
                    if v > mx then mx = v end
                    if v ~= 0 then nz = nz + 1 end
                    sa = sa + math.abs(v)
                    if i <= 8 then first[i] = v end
                end
                local avgabs = (#samples > 0) and (sa / #samples) or 0
                print(string.format("tts: stats min=%d max=%d nonzero=%d avgabs=%.2f first=%s", mn, mx, nz, avgabs, table.concat(first, ",")))
            end
            -- To avoid sending very large bursts that may overflow client buffers
            -- or be dropped by the audio path, split into smaller sub-chunks if
            -- requested by opts.play_chunk_samples or the global tts.play_chunk_samples.
            local play_chunk = opts.play_chunk_samples or tts.play_chunk_samples
            local inter_sleep = opts.play_inter_chunk_sleep or tts.play_inter_chunk_sleep
            if play_chunk and play_chunk > 0 and #samples > play_chunk then
                local i = 1
                while i <= #samples do
                    local to = math.min(i + play_chunk - 1, #samples)
                    -- copy slice [i..to]
                    local slice = {}
                    for j = i, to do slice[#slice + 1] = samples[j] end
                    while true do
                        local ok_play, accepted = pcall(speaker.playAudio, slice, volume)
                        if not ok_play then return nil, accepted end
                        if accepted then break end
                        if tts.debug then print("tts: playAudio back-pressure (slice), waiting for speaker_audio_empty") end
                        if not wait_for_speaker() then return nil, "speaker did not consume audio" end
                    end
                    if tts.debug then print("tts: queued slice samples=", #slice) end
                    if inter_sleep and inter_sleep > 0 then os.sleep(inter_sleep) end
                    i = to + 1
                end
            else
                while true do
                    local ok_play, accepted = pcall(speaker.playAudio, samples, volume)
                    if not ok_play then return nil, accepted end
                    if accepted then break end
                    if tts.debug then print("tts: playAudio back-pressure, waiting for speaker_audio_empty") end
                    if not wait_for_speaker() then return nil, "speaker did not consume audio" end
                end
                if tts.debug then print("tts: queued samples to speaker") end
            end
        end
    end
    if total_bytes == 0 then
        return nil, "server returned no audio"
    end
    return true
end

--- Synthesise `text` and play it through `speaker`.
--
-- Fetches transcoded audio from the configured endpoint and streams it.
-- Blocks until playback has been fully queued.
--
-- @tparam table speaker A wrapped speaker peripheral (e.g. `peripheral.find("speaker")`).
-- @tparam string text   The text to speak.
-- @tparam[opt] table opts Options: `endpoint`, `lang`, `voice`, `format`,
--   `speed`, `sentence_silence`, `speaker`, `headers`, `timeout`, `volume`,
--   `chunk_size`, `play_chunk_samples`, `play_inter_chunk_sleep`.
--   - `format`: One of `"pcm_u8"` (default), `"pcm_s8"`, or `"dfpwm"`.
--   - `headers`: Extra HTTP headers passed to `http.get`.
--   - `timeout`: Request timeout in seconds (defaults to `tts.timeout`).
-- @treturn[1] true On success.
-- @treturn[2] nil On failure.
-- @treturn[2] string An error message.
local function speak(speaker, text, opts)
    expect(1, speaker, "table")
    expect(2, text, "string")
    opts = opts or {}
    expect(3, opts, "table")
    if opts.headers ~= nil then expect(3, opts.headers, "table") end
    if opts.timeout ~= nil then expect(3, opts.timeout, "number") end

    local volume = opts.volume
    if volume ~= nil and (type(volume) ~= "number" or volume < 0 or volume > 3) then
        return nil, "volume must be a number between 0 and 3"
    end
    if not http then return nil, "HTTP API is disabled" end

    local ok_url, url = pcall(build_url, text, opts)
    if not ok_url then return nil, url end
    if tts.debug then print("tts: speak requesting URL=", url) end

    -- The CCLegacy http.get accepts an options table. Do not pcall this:
    -- http.get yields, and non-resumable runtimes cannot yield across pcall.
    local handle, err, response = http.get({
        url = url,
        headers = opts.headers,
        binary = true,
        timeout = opts.timeout or tts.timeout,
    })
    if not handle then
        local detail = tostring(err or "Could not connect")
        if response then
            local ok, body = pcall(function() return response.readAll() end)
            if ok and type(body) == "string" and #body > 0 then detail = body end
            pcall(function() response.close() end)
        end
        return nil, ("Request to %s failed: %s"):format(url, detail)
    end

    local code = 200
    if handle.getResponseCode then
        local ok, value = pcall(handle.getResponseCode)
        if ok and type(value) == "number" then code = value end
    end
    if code >= 400 then
        local body = "request failed"
        local ok, value = pcall(function() return handle.readAll() end)
        if ok and type(value) == "string" and #value > 0 then body = value end
        pcall(function() handle.close() end)
        return nil, ("HTTP %d: %s"):format(code, body)
    end

    -- stream yields on speaker backpressure; call it directly so the module
    -- stays usable on runtimes whose pcall cannot yield.
    local result, info = stream(speaker, handle, opts)
    pcall(function() handle.close() end)
    if not result then return nil, info end
    return true
end

--- Split text into sentence-sized requests.
--
-- Punctuation followed by whitespace ends a sentence, so abbreviations may
-- split. Good enough for announcements and status messages.
-- @tparam string text The text to split.
-- @treturn {string...} The trimmed, non-empty sentences.
local function split_sentences(text)
    text = tostring(text)
    local sentences = {}
    local start = 1
    while start <= #text do
        local s, e = text:find("[%.!?]+%s+", start)
        if not s then
            local tail = text:sub(start):match("^%s*(.-)%s*$")
            if tail ~= "" then sentences[#sentences + 1] = tail end
            break
        end
        local piece = text:sub(start, e):match("^%s*(.-)%s*$")
        if piece ~= "" then sentences[#sentences + 1] = piece end
        start = e + 1
    end
    return sentences
end

--- Speak text sentence by sentence.
--
-- Each sentence is queued with a separate [`speak`] call, so the next HTTP
-- request overlaps the speaker draining the previous sentence.
-- @tparam table speaker A wrapped speaker peripheral.
-- @tparam string text The text to speak.
-- @tparam[opt] table opts Options passed through to [`speak`].
-- @treturn[1] true On success.
-- @treturn[2] nil On failure.
-- @treturn[2] string An error message.
local function speak_sentences(speaker, text, opts)
    expect(1, speaker, "table")
    expect(2, text, "string")
    opts = opts or {}
    expect(3, opts, "table")

    local sentences = split_sentences(text)
    if #sentences == 0 then return nil, "missing text" end
    if #sentences == 1 then return speak(speaker, sentences[1], opts) end
    for index = 1, #sentences do
        local ok, err = speak(speaker, sentences[index], opts)
        if not ok then
            return nil, ("sentence %d/%d: %s"):format(index, #sentences, tostring(err))
        end
    end
    return true
end

--- Play a short test tone through the speaker to verify end-to-end audio.
-- @tparam table speaker The speaker peripheral.
-- @tparam number freq Frequency in Hz (default 440).
-- @tparam number dur  Duration in seconds (default 0.25).
-- @tparam number volume Optional volume (0..3)
local function testTone(speaker, freq, dur, volume)
    expect(1, speaker, "table")
    freq = freq or 440
    dur = dur or 0.25
    volume = volume or 1.0

    local sr = 48000
    local n = math.floor(dur * sr)
    if n <= 0 then return nil, "invalid duration" end
    if n > MAX_SAMPLES then n = MAX_SAMPLES end
    local samples = {}
    for i = 1, n do
        local v = math.sin(2 * math.pi * freq * (i - 1) / sr)
        -- scale to signed 8-bit [-128,127]
        samples[i] = math.floor(v * 60)
    end

    while not speaker.playAudio(samples, volume) do
        os.pullEvent("speaker_audio_empty")
    end
    return true
end

tts.testTone = testTone

tts.url             = build_url
tts.pcm_samples     = pcm_samples
tts.stream          = stream
tts.speak           = speak
tts.split_sentences = split_sentences
tts.speak_sentences = speak_sentences

return tts









