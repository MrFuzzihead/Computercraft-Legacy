package dan200.computercraft.core.lua;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;

import org.junit.jupiter.api.Test;

import dan200.computercraft.core.lua.lib.cobalt.CobaltMachine;

/**
 * Runtime tests for {@code cc.audio.tts}: HTTP error handling, streaming,
 * back-pressure, DFPWM decoding, chunking, and sentence playback.
 *
 * <p>
 * The Lua test stubs {@code cc.audio.dfpwm}, {@code http}, {@code os}, and the
 * speaker peripheral so the module can be exercised without a live computer.
 * The real decoder is covered by {@link CcAudioDfpwmTest}.
 * </p>
 */
class CcAudioTtsRuntimeTest {

    private static String expectSource;
    private static String ttsSource;

    private static void loadSources() throws IOException {
        if (expectSource == null) {
            expectSource = LuaRomTestSupport.readResource("/assets/computercraft/lua/rom/modules/main/cc/expect.lua");
            ttsSource = LuaRomTestSupport.readResource("/assets/computercraft/lua/rom/modules/main/cc/audio/tts.lua");
        }
    }

    /** Loads the real expect and tts sources with stubbed HTTP, os, speaker, and DFPWM modules. */
    private static String prelude() throws IOException {
        loadSources();
        return """
            package = { loaded = {} }
            do
              local fn = assert(loadstring([====[
            """ + expectSource + """
            ]====], "@cc/expect.lua"))
              package.loaded["cc.expect"] = fn()
            end
            function require(name)
              if package.loaded[name] ~= nil then return package.loaded[name] end
              error("module '" .. name .. "' not found")
            end

            S = {
              calls = {},
              samples = {},
              chunk_sizes = {},
              play_attempts = 0,
              play_failures = 0,
              play_error = nil,
              closed = false,
              response_closed = false,
              volume = nil,
              dfpwm_fail = false,
              dfpwm_samples = { 10, 20, 30 },
              dfpwm_input_type = nil,
              next_chunks = { "abc" },
              next_code = 200,
              next_error_body = "",
              next_error = nil,
              next_response = nil,
              read_error = nil,
              event_mode = "empty",
              next_timer = 0,
              last_timer = nil,
              last_timer_seconds = nil,
              cancel_timer_calls = 0,
              sleep_calls = {},
              last_read_size = nil,
            }

            package.loaded["cc.audio.dfpwm"] = {
              make_decoder = function()
                return function(input)
                  S.dfpwm_input_type = type(input)
                  if S.dfpwm_fail then error("decoder boom") end
                  if type(input) ~= "table" then
                    error("bad argument #1 (table expected, got " .. type(input) .. ")", 2)
                  end
                  return S.dfpwm_samples
                end
              end,
            }

            do
              local fn = assert(loadstring([====[
            """ + ttsSource + """
            ]====], "@cc/audio/tts.lua"))
              tts = fn()
            end

            local function make_handle(chunks, code, body)
              local index = 0
              return {
                read = function(size)
                  S.last_read_size = size
                  if S.read_error then error(S.read_error) end
                  index = index + 1
                  return chunks[index]
                end,
                close = function() S.closed = true end,
                getResponseCode = function() return code or 200 end,
                readAll = function() return body or "" end,
              }
            end

            local http_stub = {}
            http_stub.get = function(first, headers, binary)
              local url
              local opts
              if type(first) == "table" then
                url = first.url
                opts = first
              else
                url = first
                opts = { headers = headers, binary = binary }
              end
              S.calls[#S.calls + 1] = { url = url, opts = opts }
              if S.next_error then
                return nil, S.next_error, S.next_response
              end
              return make_handle(S.next_chunks, S.next_code, S.next_error_body)
            end

            local os_stub = {
              startTimer = function(seconds)
                S.next_timer = S.next_timer + 1
                S.last_timer = S.next_timer
                S.last_timer_seconds = seconds
                return S.last_timer
              end,
              cancelTimer = function(timer)
                S.cancel_timer_calls = S.cancel_timer_calls + 1
                S.cancelled_timer = timer
              end,
              pullEvent = function()
                if S.event_mode == "timeout" then
                  return "timer", S.last_timer
                elseif S.event_mode == "terminate" then
                  return "terminate"
                else
                  return "speaker_audio_empty"
                end
              end,
              sleep = function(seconds)
                S.sleep_calls[#S.sleep_calls + 1] = seconds
              end,
            }

            function __reset()
              S.calls = {}
              S.samples = {}
              S.chunk_sizes = {}
              S.play_attempts = 0
              S.play_failures = 0
              S.play_error = nil
              S.closed = false
              S.response_closed = false
              S.volume = nil
              S.dfpwm_fail = false
              S.dfpwm_samples = { 10, 20, 30 }
              S.dfpwm_input_type = nil
              S.next_chunks = { "abc" }
              S.next_code = 200
              S.next_error_body = ""
              S.next_error = nil
              S.next_response = nil
              S.read_error = nil
              S.event_mode = "empty"
              S.next_timer = 0
              S.last_timer = nil
              S.last_timer_seconds = nil
              S.cancel_timer_calls = 0
              S.sleep_calls = {}
              S.last_read_size = nil
              _G.os = os_stub
              _G.http = http_stub
              tts.endpoint = "http://test/say"
              tts.timeout = 60
              tts.debug = false
              tts.play_chunk_samples = 4096
              tts.play_inter_chunk_sleep = nil
            end

            function __speaker()
              return {
                playAudio = function(samples, volume)
                  S.play_attempts = S.play_attempts + 1
                  if S.play_error then error(S.play_error) end
                  if S.play_failures > 0 then
                    S.play_failures = S.play_failures - 1
                    return false
                  end
                  S.chunk_sizes[#S.chunk_sizes + 1] = #samples
                  for i = 1, #samples do
                    S.samples[#S.samples + 1] = samples[i]
                  end
                  if volume ~= nil then S.volume = volume end
                  return true
                end,
              }
            end

            function __handle(chunks, code, body)
              return make_handle(chunks, code, body)
            end

            function __response(body)
              return {
                readAll = function() return body end,
                close = function() S.response_closed = true end,
              }
            end
            """;
    }

    private static LuaRomTestSupport.Capture run(String body) throws IOException {
        LuaRomTestSupport.Capture capture = new LuaRomTestSupport.Capture();
        CobaltMachine machine = LuaRomTestSupport.machine(capture);
        LuaRomTestSupport.run(machine, prelude(), body);
        return capture;
    }

    private static void assertLuaOk(LuaRomTestSupport.Capture cap) {
        if (!cap.bool(0)) {
            throw new AssertionError("Lua assertion failed: " + String.valueOf(cap.at(1)));
        }
    }

    private static void assertContains(String actual, String needle) {
        assertTrue(actual.contains(needle), "'" + needle + "' not found in: " + actual);
    }

    // ── HTTP request shape and PCM playback ────────────────────────────────────

    @Test
    void speakUsesOptionsTableHeadersTimeoutAndPcm() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.next_chunks = { string.char(0, 128, 255) }
            local ok, err = tts.speak(__speaker(), "hi", {
              format = "pcm_u8",
              volume = 2,
              headers = { ["X-Api-Key"] = "secret" },
              timeout = 7,
            })
            _capture(
              ok, err, #S.calls,
              S.calls[1].url,
              S.calls[1].opts.headers["X-Api-Key"],
              S.calls[1].opts.binary,
              S.calls[1].opts.timeout,
              S.samples[1], S.samples[2], S.samples[3],
              S.volume, S.closed
            )
            """);
        assertLuaOk(cap);
        assertEquals(1.0, cap.number(2));
        assertEquals("http://test/say?text=hi&lang=en&format=pcm_u8", cap.string(3));
        assertEquals("secret", cap.string(4));
        assertEquals(Boolean.TRUE, cap.at(5));
        assertEquals(7.0, cap.number(6));
        assertEquals(-128.0, cap.number(7));
        assertEquals(0.0, cap.number(8));
        assertEquals(127.0, cap.number(9));
        assertEquals(2.0, cap.number(10));
        assertEquals(Boolean.TRUE, cap.at(11));
    }

    @Test
    void speakDefaultsToPcmU8AndTimeout60() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok, err = tts.speak(__speaker(), "hi")
            _capture(ok, err, S.calls[1].url, S.calls[1].opts.timeout, #S.samples)
            """);
        assertLuaOk(cap);
        assertEquals("http://test/say?text=hi&lang=en&format=pcm_u8", cap.string(2));
        assertEquals(60.0, cap.number(3));
        assertEquals(3.0, cap.number(4));
    }

    @Test
    void speakPassesNewUrlOptions() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok = tts.speak(__speaker(), "hi", {
              speed = 0.5,
              sentence_silence = 0.2,
              speaker = "bob",
            })
            _capture(ok, S.calls[1].url)
            """);
        assertLuaOk(cap);
        assertContains(cap.string(1), "speed=0.5");
        assertContains(cap.string(1), "sentence_silence=0.2");
        assertContains(cap.string(1), "speaker=bob");
    }

    @Test
    void speaksDfpwmWithTableDecoder() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.dfpwm_samples = { 10, 20, 30 }
            local ok, err = tts.speak(__speaker(), "hi", { format = "dfpwm" })
            _capture(ok, err, S.dfpwm_input_type, #S.samples,
              S.samples[1], S.samples[2], S.samples[3], S.closed)
            """);
        assertLuaOk(cap);
        assertEquals("table", cap.string(2));
        assertEquals(3.0, cap.number(3));
        assertEquals(10.0, cap.number(4));
        assertEquals(20.0, cap.number(5));
        assertEquals(30.0, cap.number(6));
        assertEquals(Boolean.TRUE, cap.at(7));
    }

    // ── HTTP failure and status handling ───────────────────────────────────────

    @Test
    void returnsResponseErrorBodyAndClosesResponse() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.next_error = "404 Not Found"
            S.next_response = __response("no voice for xx")
            local ok, err = tts.speak(__speaker(), "hi")
            _capture(ok, err, S.response_closed, #S.calls)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "no voice for xx");
        assertEquals(Boolean.TRUE, cap.at(2));
        assertEquals(1.0, cap.number(3));
    }

    @Test
    void returnsHttpStatusAndBodyOnNon2xxHandle() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.next_code = 404
            S.next_error_body = "no voice for xx"
            local ok, err = tts.speak(__speaker(), "hi")
            _capture(ok, err, S.closed)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "HTTP 404");
        assertContains(cap.string(1), "no voice for xx");
        assertEquals(Boolean.TRUE, cap.at(2));
    }

    @Test
    void rejectsZeroByteResponse() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.next_chunks = {}
            local ok, err = tts.speak(__speaker(), "hi")
            _capture(ok, err, S.closed)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "no audio");
        assertEquals(Boolean.TRUE, cap.at(2));
    }

    @Test
    void rejectsInvalidVolumeBeforeRequesting() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok, err = tts.speak(__speaker(), "hi", { volume = 4 })
            local ok_stream, err_stream = tts.stream(__speaker(), __handle({ "abc" }), {
              format = "pcm_u8",
              volume = -1,
            })
            _capture(ok, err, ok_stream, err_stream, #S.calls)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "volume");
        assertTrue(cap.at(2) == null);
        assertContains(cap.string(3), "volume");
        assertEquals(0.0, cap.number(4));
    }

    @Test
    void rejectsUnsupportedFormatAndMissingEndpoint() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok1, err1 = tts.speak(__speaker(), "hi", { format = "wav" })
            tts.endpoint = nil
            local ok2, err2 = tts.speak(__speaker(), "hi")
            _capture(ok1, err1, ok2, err2, #S.calls)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "Unsupported format");
        assertTrue(cap.at(2) == null);
        assertContains(cap.string(3), "endpoint");
        assertEquals(0.0, cap.number(4));
    }

    @Test
    void rejectsInvalidSpeakerAndHandle() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok1, err1 = tts.stream({}, __handle({ "abc" }), { format = "dfpwm" })
            local ok2, err2 = tts.stream(__speaker(), {}, { format = "dfpwm" })
            _capture(ok1, err1, ok2, err2)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "playAudio");
        assertTrue(cap.at(2) == null);
        assertContains(cap.string(3), "handle");
    }

    @Test
    void rejectsWhenHttpIsDisabled() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            _G.http = nil
            local ok, err = tts.speak(__speaker(), "hi")
            _capture(ok, err, #S.calls)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "HTTP API is disabled");
        assertEquals(0.0, cap.number(2));
    }

    @Test
    void streamReturnsReadDecoderAndSpeakerErrors() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.read_error = "read boom"
            local ok1, err1 = tts.stream(__speaker(), __handle({ "abc" }), { format = "pcm_u8" })

            __reset()
            S.dfpwm_fail = true
            local ok2, err2 = tts.stream(__speaker(), __handle({ "abc" }), { format = "dfpwm" })

            __reset()
            S.play_error = "speaker boom"
            local ok3, err3 = tts.stream(__speaker(), __handle({ "abc" }), { format = "pcm_u8" })

            _capture(ok1, err1, ok2, err2, ok3, err3)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "read boom");
        assertTrue(cap.at(2) == null);
        assertContains(cap.string(3), "decoder boom");
        assertTrue(cap.at(4) == null);
        assertContains(cap.string(5), "speaker boom");
    }

    // ── Chunking and speaker back-pressure ─────────────────────────────────────

    @Test
    void splitsLargeSampleBuffersIntoPlayAudioChunks() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            tts.play_chunk_samples = 2
            S.dfpwm_samples = { 10, 20, 30 }
            local ok = tts.speak(__speaker(), "hi", { format = "dfpwm" })
            _capture(ok, #S.chunk_sizes, S.chunk_sizes[1], S.chunk_sizes[2], #S.samples)
            """);
        assertLuaOk(cap);
        assertEquals(2.0, cap.number(1));
        assertEquals(2.0, cap.number(2));
        assertEquals(1.0, cap.number(3));
        assertEquals(3.0, cap.number(4));
    }

    @Test
    void waitsForSpeakerEmptyAndRetries() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.play_failures = 1
            S.dfpwm_samples = { 10, 20, 30 }
            local ok = tts.speak(__speaker(), "hi", { format = "dfpwm" })
            _capture(ok, S.play_attempts, #S.chunk_sizes, S.cancel_timer_calls, S.last_timer_seconds)
            """);
        assertLuaOk(cap);
        assertEquals(2.0, cap.number(1));
        assertEquals(1.0, cap.number(2));
        assertEquals(1.0, cap.number(3));
        assertEquals(5.0, cap.number(4));
    }

    @Test
    void timesOutWhenSpeakerNeverDrains() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            S.play_failures = 5
            S.event_mode = "timeout"
            S.dfpwm_samples = { 10, 20, 30 }
            local ok, err = tts.speak(__speaker(), "hi", { format = "dfpwm" })
            _capture(ok, err, S.play_attempts, S.closed)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "did not consume");
        assertEquals(1.0, cap.number(2));
        assertEquals(Boolean.TRUE, cap.at(3));
    }

    @Test
    void streamDoesNotCloseHandle() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok, err = tts.stream(__speaker(), __handle({ string.char(0, 128, 255) }), {
              format = "pcm_u8",
            })
            _capture(ok, err, S.closed, S.samples[1], S.samples[3])
            """);
        assertLuaOk(cap);
        assertEquals(Boolean.FALSE, cap.at(2));
        assertEquals(-128.0, cap.number(3));
        assertEquals(127.0, cap.number(4));
    }

    // ── Sentence splitting and playback ───────────────────────────────────────

    @Test
    void splitsTextIntoSentences() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            local sentences = tts.split_sentences("Hello world. How are you? Fine!")
            local two = tts.split_sentences("Hi!  Bye?")
            _capture(
              #sentences, sentences[1], sentences[2], sentences[3],
              #two, two[1], two[2],
              #tts.split_sentences("   "), #tts.split_sentences("Hello")
            )
            """);
        assertEquals(3.0, cap.number(0));
        assertEquals("Hello world.", cap.string(1));
        assertEquals("How are you?", cap.string(2));
        assertEquals("Fine!", cap.string(3));
        assertEquals(2.0, cap.number(4));
        assertEquals("Hi!", cap.string(5));
        assertEquals("Bye?", cap.string(6));
        assertEquals(0.0, cap.number(7));
        assertEquals(1.0, cap.number(8));
    }

    @Test
    void speaksSentencesAsSeparateRequests() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok = tts.speak_sentences(__speaker(), "Hi. Bye.")
            _capture(ok, #S.calls, S.calls[1].url, S.calls[2].url, #S.samples)
            """);
        assertLuaOk(cap);
        assertEquals(2.0, cap.number(1));
        assertContains(cap.string(2), "text=Hi.");
        assertContains(cap.string(3), "text=Bye.");
        assertEquals(6.0, cap.number(4));
    }

    @Test
    void singleSentenceUsesOneRequest() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok = tts.speak_sentences(__speaker(), "Hello")
            _capture(ok, #S.calls, #S.samples)
            """);
        assertLuaOk(cap);
        assertEquals(1.0, cap.number(1));
        assertEquals(3.0, cap.number(2));
    }

    @Test
    void sentencePlaybackErrorIncludesIndex() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local calls = 0
            local speaker = {
              playAudio = function()
                calls = calls + 1
                if calls == 2 then error("second boom") end
                return true
              end,
            }
            local ok, err = tts.speak_sentences(speaker, "Hi. Bye.")
            _capture(ok, err)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "sentence 2/2");
        assertContains(cap.string(1), "second boom");
    }

    @Test
    void emptySentenceTextReturnsMissingText() throws Exception {
        LuaRomTestSupport.Capture cap = run("""
            __reset()
            local ok, err = tts.speak_sentences(__speaker(), "   ")
            _capture(ok, err, #S.calls)
            """);
        assertTrue(cap.at(0) == null);
        assertContains(cap.string(1), "missing text");
        assertEquals(0.0, cap.number(2));
    }
}
