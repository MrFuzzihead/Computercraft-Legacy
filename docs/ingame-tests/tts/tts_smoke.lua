-- cc.audio.tts in-game validation.
--
-- Copy this file to a computer that has a speaker attached, or set:
--   settings.set("tts.endpoint", "http://your-transcoder.example/say")
-- and run:
--   tts_smoke
--
-- Offline checks run without a speaker or endpoint. Real playback checks
-- SKIP when no speaker is attached or the endpoint is unreachable.
-- The transcript is written to /tts-test-results.txt.

local ENDPOINT = settings.get("tts.endpoint") or "http://localhost:8080/say"
local RESULT_PATH = "/tts-test-results.txt"

local P, F, S = 0, 0, 0
local _transcript = {}
local fails, skips = {}, {}

local function pass(label)
  P = P + 1
  _transcript[#_transcript + 1] = "OK   " .. label
end

local function ok(label, cond, detail)
  if cond then
    pass(label)
  else
    F = F + 1
    local line = label .. ((detail ~= nil) and ("  [" .. tostring(detail) .. "]") or "")
    fails[#fails + 1] = line
    _transcript[#_transcript + 1] = "FAIL " .. line
  end
end

local function eq(label, expected, got)
  ok(label, expected == got, "expected " .. tostring(expected) .. " got " .. tostring(got))
end

local function contains(label, value, needle)
  ok(label, tostring(value):find(needle, 1, true) ~= nil,
    "'" .. tostring(needle) .. "' not in " .. tostring(value))
end

local function skip(label, detail)
  S = S + 1
  local line = label .. ((detail ~= nil) and ("  [" .. tostring(detail) .. "]") or "")
  skips[#skips + 1] = line
  _transcript[#_transcript + 1] = "SKIP " .. line
  print("SKIP " .. line)
end

local function group(name, fn)
  print("== " .. name .. " ==")
  local okRun, err = pcall(fn)
  if not okRun then ok(name .. " crashed", false, err) end
end

local function finish(name)
  local lines = { "RESULT " .. name }
  lines[#lines + 1] = "  passed " .. P .. "   failed " .. F .. "   skipped " .. S
  for _, f in ipairs(fails) do lines[#lines + 1] = "  FAIL " .. f end
  for _, k in ipairs(skips) do lines[#lines + 1] = "  SKIP " .. k end
  for _, line in ipairs(_transcript) do lines[#lines + 1] = "    " .. line end

  local h = fs.open(RESULT_PATH, "w")
  if h then
    for _, line in ipairs(lines) do h.write(line .. "\n") end
    h.close()
  else
    printError("Could not write " .. RESULT_PATH)
  end

  term.clear()
  term.setCursorPos(1, 1)
  for i = 1, math.min(#fails, 5) do print("FAIL " .. fails[i]) end
  if #fails > 5 then print("... and " .. (#fails - 5) .. " more") end
  for i = 1, math.min(#skips, 3) do print("SKIP " .. skips[i]) end
  print("File: " .. RESULT_PATH)
  print("RESULT " .. name .. ": passed " .. P .. "   failed " .. F .. "   skipped " .. S)
end

term.clear()
term.setCursorPos(1, 1)

local ttsPresent, tts = pcall(require, "cc.audio.tts")
if not ttsPresent then
  printError("cc.audio.tts failed to load: " .. tostring(tts))
  return
end

-- ---------------------------------------------------------------------------
group("module surface", function()
  eq("default timeout is 60 seconds", 60, tts.timeout)
  eq("default play_chunk_samples", 4096, tts.play_chunk_samples)
  eq("url is exported", "function", type(tts.url))
  eq("pcm_samples is exported", "function", type(tts.pcm_samples))
  eq("stream is exported", "function", type(tts.stream))
  eq("speak is exported", "function", type(tts.speak))
  eq("testTone is exported", "function", type(tts.testTone))
  eq("split_sentences is exported", "function", type(tts.split_sentences))
  eq("speak_sentences is exported", "function", type(tts.speak_sentences))
end)

-- ---------------------------------------------------------------------------
group("url construction", function()
  local url = tts.url("hello world", {
    endpoint = "http://x.test/say",
    lang = "en",
    voice = "a b",
    format = "pcm_s8",
    speed = 0.5,
    sentence_silence = 0.2,
    speaker = "bob",
  })
  contains("text is percent-encoded", url, "text=hello%20world")
  contains("lang is included", url, "lang=en")
  contains("format is included", url, "format=pcm_s8")
  contains("voice is encoded", url, "voice=a%20b")
  contains("speed is included", url, "speed=0.5")
  contains("sentence_silence is included", url, "sentence_silence=0.2")
  contains("speaker is included", url, "speaker=bob")

  local defaultUrl = tts.url("hi", { endpoint = "http://x.test/say" })
  contains("default format stays pcm_u8", defaultUrl, "format=pcm_u8")

  local numericSpeaker = tts.url("hi", { endpoint = "http://x.test/say", speaker = 7 })
  contains("numeric speaker is accepted", numericSpeaker, "speaker=7")

  local badSpeakerOk, badSpeakerErr = pcall(tts.url, "hi", {
    endpoint = "http://x.test/say",
    speaker = {},
  })
  ok("table speaker is rejected", not badSpeakerOk, badSpeakerErr)
  contains("speaker error names accepted types", badSpeakerErr, "string or number")

  local badSpeedOk, badSpeedErr = pcall(tts.url, "hi", {
    endpoint = "http://x.test/say",
    speed = "fast",
  })
  ok("string speed is rejected", not badSpeedOk, badSpeedErr)
end)

-- ---------------------------------------------------------------------------
group("PCM conversion", function()
  local u = tts.pcm_samples(string.char(0, 128, 255), "pcm_u8")
  eq("pcm_u8 0", -128, u[1])
  eq("pcm_u8 128", 0, u[2])
  eq("pcm_u8 255", 127, u[3])

  local s = tts.pcm_samples(string.char(0, 128, 255), "pcm_s8")
  eq("pcm_s8 0", 0, s[1])
  eq("pcm_s8 128", -128, s[2])
  eq("pcm_s8 255", -1, s[3])
end)

-- ---------------------------------------------------------------------------
group("input validation", function()
  local savedEndpoint = tts.endpoint
  tts.endpoint = "http://x.test/say"

  local okVolume, errVolume = tts.speak({ playAudio = function() return true end }, "hi", {
    volume = 4,
  })
  ok("invalid volume returns nil", okVolume == nil, "got " .. tostring(okVolume))
  contains("invalid volume error", errVolume, "volume")

  local okFormat, errFormat = tts.speak({ playAudio = function() return true end }, "hi", {
    format = "wav",
  })
  ok("unsupported format returns nil", okFormat == nil, "got " .. tostring(okFormat))
  contains("unsupported format error", errFormat, "Unsupported format")

  tts.endpoint = nil
  local okEndpoint, errEndpoint = tts.speak({ playAudio = function() return true end }, "hi")
  ok("missing endpoint returns nil", okEndpoint == nil, "got " .. tostring(okEndpoint))
  contains("missing endpoint error", errEndpoint, "endpoint")
  tts.endpoint = savedEndpoint

  local okSpeaker, errSpeaker = tts.stream({}, { read = function() return nil end }, { format = "pcm_u8" })
  ok("speaker without playAudio is rejected", okSpeaker == nil, "got " .. tostring(okSpeaker))
  contains("speaker error names playAudio", errSpeaker, "playAudio")

  local okHandle, errHandle = tts.stream({ playAudio = function() return true end }, {}, { format = "pcm_u8" })
  ok("handle without read is rejected", okHandle == nil, "got " .. tostring(okHandle))
  contains("handle error names handle", errHandle, "handle")
end)

-- ---------------------------------------------------------------------------
group("sentence splitting", function()
  local sentences = tts.split_sentences("Hello world. How are you? Fine!")
  eq("three sentences", 3, #sentences)
  eq("first sentence", "Hello world.", sentences[1])
  eq("second sentence", "How are you?", sentences[2])
  eq("third sentence", "Fine!", sentences[3])

  local two = tts.split_sentences("Hi!  Bye?")
  eq("double space is trimmed", 2, #two)
  eq("first trimmed sentence", "Hi!", two[1])
  eq("second trimmed sentence", "Bye?", two[2])

  eq("whitespace has no sentences", 0, #tts.split_sentences("   "))
  eq("single sentence stays one", 1, #tts.split_sentences("Hello"))

  local okEmpty, errEmpty = tts.speak_sentences({}, "   ")
  ok("empty speak_sentences returns nil", okEmpty == nil, "got " .. tostring(okEmpty))
  contains("empty speak_sentences error", errEmpty, "missing text")
end)

-- ---------------------------------------------------------------------------
group("real audio", function()
  local speaker = peripheral.find("speaker")
  if not speaker then
    skip("real speaker playback", "no speaker attached")
    return
  end

  local toneOk, toneErr = tts.testTone(speaker, 440, 0.1, 0.5)
  ok("testTone plays", toneOk == true, toneErr)

  if not http then
    skip("real TTS playback", "HTTP API is disabled")
    return
  end

  local function isEnvironmentFailure(err)
    err = tostring(err)
    return err:find("Request to", 1, true) ~= nil
      or err:find("Domain not permitted", 1, true) ~= nil
      or err:find("Request timed out", 1, true) ~= nil
  end

  local function skipEnvironment(label, err)
    local detail = tostring(err)
    if detail:find("Domain not permitted", 1, true) then
      detail = detail
        .. " -- private/local HTTP target; set http_allow_local=true in ComputerCraft.cfg"
    end
    skip(label, detail)
  end

  local speakOk, speakErr = tts.speak(speaker, "Hello from ComputerCraft.", {
    endpoint = ENDPOINT,
    timeout = 15,
  })
  if speakOk then
    pass("speak default pcm_u8")
  elseif isEnvironmentFailure(speakErr) then
    skipEnvironment("speak default pcm_u8", speakErr)
    print("Hint: set http_allow_local=true for localhost/private endpoints, or configure tts.endpoint.")
  else
    ok("speak default pcm_u8", false, speakErr)
  end

  local dfpwmOk, dfpwmErr = tts.speak(speaker, "DFPWM check.", {
    endpoint = ENDPOINT,
    format = "dfpwm",
    timeout = 15,
  })
  if dfpwmOk then
    pass("speak dfpwm with table decoder")
  elseif isEnvironmentFailure(dfpwmErr) then
    skipEnvironment("speak dfpwm with table decoder", dfpwmErr)
  else
    ok("speak dfpwm with table decoder", false, dfpwmErr)
  end

  local optionsOk, optionsErr = tts.speak(speaker, "Options check.", {
    endpoint = ENDPOINT,
    speed = 1.0,
    sentence_silence = 0.1,
    timeout = 15,
  })
  if optionsOk then
    pass("speak with speed and sentence_silence")
  elseif isEnvironmentFailure(optionsErr) then
    skipEnvironment("speak with speed and sentence_silence", optionsErr)
  else
    ok("speak with speed and sentence_silence", false, optionsErr)
  end

  local sentencesOk, sentencesErr = tts.speak_sentences(speaker, "First sentence. Second sentence.", {
    endpoint = ENDPOINT,
    timeout = 15,
  })
  if sentencesOk then
    pass("speak_sentences queues two requests")
  elseif isEnvironmentFailure(sentencesErr) then
    skipEnvironment("speak_sentences queues two requests", sentencesErr)
  else
    ok("speak_sentences queues two requests", false, sentencesErr)
  end
end)

finish("cc.audio.tts smoke")
