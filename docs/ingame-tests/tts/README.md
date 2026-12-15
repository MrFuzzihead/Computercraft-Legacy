# cc.audio.tts in-game validation

Validates the `cc.audio.tts` cleanup in a real ComputerCraft computer: URL
options, PCM conversion, input validation, sentence splitting, the exported
surface, and optional real speaker/HTTP playback.

## Run

Copy `tts_smoke.lua` to a computer with a speaker attached. Either edit the
file or configure the endpoint once:

```lua
settings.set("tts.endpoint", "http://your-transcoder.example/say")
```

The default is `http://localhost:8080/say`. Note that CCLegacy blocks loopback
and private addresses by default (`http_allow_local = false` in
`ComputerCraft.cfg`); set that to `true` if the transcoder runs on the server
host, or use a reachable public hostname.

Then run:

```text
tts_smoke
```

The script writes `/tts-test-results.txt`. Offline checks always run; tests that
need a speaker or a reachable endpoint report `SKIP` with the reason instead of
failing the whole run.

## Manual checks

- Listen for the short 440 Hz test tone before the spoken checks.
- Confirm the PCM, DFPWM, and sentence-chunked playback are audible and not
  garbled.
- Try an invalid volume or format at the shell; `tts.speak` should return
  `nil, error` rather than crash the program.
