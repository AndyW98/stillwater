# Changelog

## [3.4.0](https://github.com/AndyW98/stillwater/compare/v3.3.0...v3.4.0) (2026-12-22)

### Features

* convert several PDFs to MusicXML at once ([cf9d417](https://github.com/AndyW98/stillwater/commit/cf9d417e9292fa5d42297185ac30dac12e4286af)), closes [#121](https://github.com/AndyW98/stillwater/issues/121)
* **scores:** remember how each score was converted ([af2b821](https://github.com/AndyW98/stillwater/commit/af2b821f9f74d3a7ada667c2233b209658a6a305))
* **scores:** show in Music details when a converted score is out of date ([38f86e2](https://github.com/AndyW98/stillwater/commit/38f86e2d7f336a63ebc15f9617b289b5a5ae5e15))

### Bug fixes

* **backup:** never relink the app's own files on restore ([90a8e43](https://github.com/AndyW98/stillwater/commit/90a8e4388f7e5c68aaad1d2155aaa232926011f5)), closes [#117](https://github.com/AndyW98/stillwater/issues/117)
* **backup:** only relink content:// references on restore ([d10640c](https://github.com/AndyW98/stillwater/commit/d10640cb47bb9633076969253d91dfda30faae6c)), closes [#117](https://github.com/AndyW98/stillwater/issues/117) [#126](https://github.com/AndyW98/stillwater/issues/126)

## [3.3.0](https://github.com/AndyW98/stillwater/compare/v3.2.0...v3.3.0) (2026-12-17)

### Features

* add a shared conversions queue to Downloads ([9132389](https://github.com/AndyW98/stillwater/commit/91323898aabd18dac672fa685f1fbd5923299a9d)), closes [#122](https://github.com/AndyW98/stillwater/issues/122)

### Bug fixes

* read one WorkManager record through its flow ([db5e1a1](https://github.com/AndyW98/stillwater/commit/db5e1a188946f11032523f0d648074224e6f20e5))

## [3.2.0](https://github.com/AndyW98/stillwater/compare/v3.1.0...v3.2.0) (2026-12-17)

### Features

* **practice:** playback transposition and instrument metadata for MusicXML scores ([5ee0502](https://github.com/AndyW98/stillwater/commit/5ee05026674b6b2a818a1a4ff11bc8e88f06f048))

### Bug fixes

* **concerts:** finish a quick drag where the finger stops ([31ec8e8](https://github.com/AndyW98/stillwater/commit/31ec8e8472919786b260e5e4ec13d1bf5afd6149)), closes [#118](https://github.com/AndyW98/stillwater/issues/118)
* **concerts:** make drag-to-reorder reliable and scroll at the edges ([1322526](https://github.com/AndyW98/stillwater/commit/1322526d9e430c4dc068af046f3ec4d0d4a79509))
* **reader:** keep the MusicXML action visible outside Concert Mode ([4fefde6](https://github.com/AndyW98/stillwater/commit/4fefde6795ce1019345ffffbfd42176ef27c9f09))
* **reader:** show a concert's later pieces once their PDF opens instead of as failed ([0353cd7](https://github.com/AndyW98/stillwater/commit/0353cd7e9c0cbbce7da2d1baad666b8d6936950a))
* **share:** keep the real name of files shared into Stillwater ([738219b](https://github.com/AndyW98/stillwater/commit/738219b5a7603ccfedbe468ed7131ab0193ea9a3)), closes [#119](https://github.com/AndyW98/stillwater/issues/119)

## [3.1.0](https://github.com/AndyW98/stillwater/compare/v3.0.0...v3.1.0) (2026-12-05)

### Features

* **concerts:** map a setlist's pieces onto one page sequence ([8f7a214](https://github.com/AndyW98/stillwater/commit/8f7a2141d89fcc26a1a1664ad4f33c5b83db44de)), closes [#93](https://github.com/AndyW98/stillwater/issues/93)
* **concerts:** read a setlist's PDF pieces as one continuous scroll ([e4f9e12](https://github.com/AndyW98/stillwater/commit/e4f9e12651a48aaefeca787e8fc2370f7570a3e6)), closes [#93](https://github.com/AndyW98/stillwater/issues/93)
* **concerts:** show Add to concert in the library selection ([178dfe4](https://github.com/AndyW98/stillwater/commit/178dfe4d5b6f82d1eb4a55b7edc3248b3a059fa5))
* **library:** hide generated MusicXML behind its photo or PDF source ([6220498](https://github.com/AndyW98/stillwater/commit/62204986d0a9979122445a969e9df31ea6177275))
* **reader:** collapse navigation when opening scores ([b12f231](https://github.com/AndyW98/stillwater/commit/b12f231a0cf64c89fb729ab37d4745d0a12c71d7))
* **recording:** keep recording with the screen off ([192cba8](https://github.com/AndyW98/stillwater/commit/192cba8491f8a10d9067126a2e8b6312f16c7f48))
* **score:** play both staves of a grand staff by default ([#112](https://github.com/AndyW98/stillwater/issues/112)) ([2ec111e](https://github.com/AndyW98/stillwater/commit/2ec111e813d274235c8a3353f766db9bbf74e4c6))
* **score:** preserve staff identities in conversion and playback ([fe57dc5](https://github.com/AndyW98/stillwater/commit/fe57dc58d87dad5d077ba684e28a73f3d20c46f3)), closes [#112](https://github.com/AndyW98/stillwater/issues/112)
* **score:** run PDF conversion as recoverable background work ([3353fa1](https://github.com/AndyW98/stillwater/commit/3353fa16f4637f6f2ea85a000f726173f2c5f9a8))

### Bug fixes

* **concerts:** keep a visible exit in concert mode ([9740e0b](https://github.com/AndyW98/stillwater/commit/9740e0bc79d21d1f1f90ef3aad1dfe08ca0c3312))
* **recording:** recover unfinished takes without duplicating them ([18d31a2](https://github.com/AndyW98/stillwater/commit/18d31a22457626dd0ee957159ceab18d6b83cfe7))

## [3.0.0](https://github.com/AndyW98/stillwater/compare/v2.12.1...v3.0.0) (2026-12-04)

### ⚠ BREAKING CHANGES

* the in-app browser is gone: the Files / Browser tabs,
Assistant options > Open browser, the assistant's browser_* tools,
Settings > AI > Browser home page, the Browse / Interact approvals and
site exceptions, and Settings > About > Debug mode (it only showed
browser details). Links and OpenRouter sign-in open in the system browser.

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_011PQ9DUX4c4xstPYnRhDMrx

### Features

* **concerts:** pre-concert check ([f35adac](https://github.com/AndyW98/stillwater/commit/f35adaca2e221b3341c245d5704423e1bf649240))
* remove the Files tab and the in-app browser ([59b61df](https://github.com/AndyW98/stillwater/commit/59b61df9c458cbde29bce33229cfe3c99b5a842a)), closes [#88](https://github.com/AndyW98/stillwater/issues/88)
* **score:** follow repeats and D.S./D.C., loop a range, retime while playing ([8e59ba6](https://github.com/AndyW98/stillwater/commit/8e59ba61dbd8c96da68e2c39f73c40f7f95ad0c0))
* **score:** independent metronome that playback joins on the beat ([e7892ec](https://github.com/AndyW98/stillwater/commit/e7892ec5cdd678ae7de6b483797385df3dde8bd6))
* **score:** loop bars, live tempo and repeats on the score screen and play bar ([aaeedf6](https://github.com/AndyW98/stillwater/commit/aaeedf6d946dae972eb2218c0f639b1a00069a3e))
* **score:** practise one part or voice, with optional accompaniment ([259e11f](https://github.com/AndyW98/stillwater/commit/259e11fb29859d0a3c153c0232613739a3685ca0))
* **settings:** install verified GitHub release updates ([c234b53](https://github.com/AndyW98/stillwater/commit/c234b53e14dc6964a78b0a26a4a8df239bfc2dc6))

### Bug fixes

* **reader:** reopen PDF scores with a fresh renderer ([fe1f354](https://github.com/AndyW98/stillwater/commit/fe1f35403fd5c9baae2fdf827ad2482c66cfa832))
* **score:** choose a measure or beat while paused, and play from there ([159895b](https://github.com/AndyW98/stillwater/commit/159895be34a1758958958cffe4cd952bcbb0f36a)), closes [#86](https://github.com/AndyW98/stillwater/issues/86) [#76](https://github.com/AndyW98/stillwater/issues/76)

## [2.12.1](https://github.com/AndyW98/stillwater/compare/v2.12.0...v2.12.1) (2026-12-03)

### Bug fixes

* **ai:** stop an abandoned OpenRouter sign-in after its time-out ([94b3254](https://github.com/AndyW98/stillwater/commit/94b32545cee3706feb869561ab559bf6f83761b1))
* **score:** open compressed MusicXML in the score viewer ([035b941](https://github.com/AndyW98/stillwater/commit/035b941cb99ad4514044206baf26e1f552ea379a))

## [2.12.0](https://github.com/AndyW98/stillwater/compare/v2.11.1...v2.12.0) (2026-12-03)

### Features

* **concerts:** build concert programmes and play them in Concert Mode ([5ea09b9](https://github.com/AndyW98/stillwater/commit/5ea09b9135f981eac9d2ea1e82e4fef2d3666483))
* **concerts:** store concerts and their programmes ([d8cb40e](https://github.com/AndyW98/stillwater/commit/d8cb40e900c0dd7f233299094dae1f6e26720ca5))
* **recording:** crash-safe takes that are recovered on the next launch ([af07a0f](https://github.com/AndyW98/stillwater/commit/af07a0f533eaac47f3f155a74dda53e24acff1cc)), closes [#30](https://github.com/AndyW98/stillwater/issues/30)
* **recording:** level meter, clipping warning and sound check ([efbff75](https://github.com/AndyW98/stillwater/commit/efbff757cf6ba14645567f07c7c303c54a5dec91)), closes [#27](https://github.com/AndyW98/stillwater/issues/27)
* **recording:** quality setting and microphone choice ([f1b06a4](https://github.com/AndyW98/stillwater/commit/f1b06a4e11dfc6466fe7b89a0b778552416e7450)), closes [#26](https://github.com/AndyW98/stillwater/issues/26)

### Bug fixes

* **reader:** start Concert Mode at page one and keep the practice page ([7095ab4](https://github.com/AndyW98/stillwater/commit/7095ab445e9e2aecd7b751662f3c8903b2921b8b))

## [2.11.1](https://github.com/AndyW98/stillwater/compare/v2.11.0...v2.11.1) (2026-12-02)

### Bug fixes

* **library:** open JPG and PNG photos in the image viewer ([788e1a1](https://github.com/AndyW98/stillwater/commit/788e1a182418c866c2af8f4b6b51bed0de8e0164)), closes [#75](https://github.com/AndyW98/stillwater/issues/75)

## [2.11.0](https://github.com/AndyW98/stillwater/compare/v2.10.0...v2.11.0) (2026-12-02)

### Features

* **library:** open photos in an in-app image viewer with play-along ([35d64c2](https://github.com/AndyW98/stillwater/commit/35d64c2a38dc9cc30fa3225565928e337258151a))
* **reader:** play along on the original page with a measure play bar ([9fd81f9](https://github.com/AndyW98/stillwater/commit/9fd81f9e867663145093979260bb53fe36e3281e))
* **score:** map converted music to where it is on the page ([9267a0c](https://github.com/AndyW98/stillwater/commit/9267a0cf1b615ff1a07edf0cd4a4980defe3bcdc))
* **score:** play-along session, measure play bar and page following ([3d15e12](https://github.com/AndyW98/stillwater/commit/3d15e12a6ce1686c4251f013c3a1e6815469567b)), closes [#49](https://github.com/AndyW98/stillwater/issues/49)
* **score:** skip rest-only bars while practising ([1a3d7d8](https://github.com/AndyW98/stillwater/commit/1a3d7d8cfe08c12a7c224ac49ae268290b2c0e8c))
* **theme:** add Royal Purple and Royal Blue colour themes ([de38df1](https://github.com/AndyW98/stillwater/commit/de38df14ef104382c9f5af807911be956e477848))

### Bug fixes

* **score:** always show a way out of the score and restore the system bars ([901242b](https://github.com/AndyW98/stillwater/commit/901242bfb22aaa9360eecd758ea62971bc3339f3))

## [2.10.0](https://github.com/AndyW98/stillwater/compare/v2.9.0...v2.10.0) (2026-12-02)

### Features

* share files with other apps and receive them from Android's share sheet ([8585f6e](https://github.com/AndyW98/stillwater/commit/8585f6ebfd464d214d1062fb1dbec6301a61fdc2))

### Bug fixes

* copy files shared from other apps before importing them ([f07e44a](https://github.com/AndyW98/stillwater/commit/f07e44ae1c74d5783e6766ea3356c8cd0f2af0ca)), closes [#52](https://github.com/AndyW98/stillwater/issues/52) [#68](https://github.com/AndyW98/stillwater/issues/68)

## [2.9.0](https://github.com/AndyW98/stillwater/compare/v2.8.0...v2.9.0) (2026-12-02)

### Features

* **library:** music groups, instruments and genres for sheet music ([0d8a533](https://github.com/AndyW98/stillwater/commit/0d8a533172ca1afc1b428d43eb76755521b2f524)), closes [#68](https://github.com/AndyW98/stillwater/issues/68)
* **reader:** half-page turns and two pages side by side ([21a37cf](https://github.com/AndyW98/stillwater/commit/21a37cf3fd37c7f219b6027a8d07014faf5dcc70))

## [2.8.0](https://github.com/AndyW98/stillwater/compare/v2.7.0...v2.8.0) (2026-12-02)

### Features

* **score:** read sheet music photos line by line, straightened and in halves ([39d2edb](https://github.com/AndyW98/stillwater/commit/39d2edb22ff0f95adea450847dabd7feb8772330)), closes [#50](https://github.com/AndyW98/stillwater/issues/50)

## [2.7.0](https://github.com/AndyW98/stillwater/compare/v2.6.0...v2.7.0) (2026-12-02)

### Features

* **ai:** download on-device models from Hugging Face ([d9c1589](https://github.com/AndyW98/stillwater/commit/d9c1589776d4d0dbcb14e288984cf601c5626bf3))
* **library:** mark files as sheet music, books or programmes ([a765684](https://github.com/AndyW98/stillwater/commit/a765684ca286e37f073eba516f9568f7069f75bb)), closes [#65](https://github.com/AndyW98/stillwater/issues/65)
* **reader:** float the annotation toolbar over the page with an edge handle ([5479f76](https://github.com/AndyW98/stillwater/commit/5479f76a005426f578ec03ca388127257b5dd9ae))
* **reader:** read PDF books aloud on the phone ([e9a90d2](https://github.com/AndyW98/stillwater/commit/e9a90d2b2cadcb52a6cd5e8e5d0c851ca2abe592))
* **score:** play a score back with a metronome ([dfb6210](https://github.com/AndyW98/stillwater/commit/dfb6210c9fc18e2e169a1ec13b9006e5ac7e656d))

### Bug fixes

* **ai:** explain Claude key errors instead of a bare 400 ([d183dbc](https://github.com/AndyW98/stillwater/commit/d183dbc47783db64e6d1914e8a7661c084ad737d))

## [2.6.0](https://github.com/AndyW98/stillwater/compare/v2.5.0...v2.6.0) (2026-12-01)

### Features

* **reader:** add Concert Mode for distraction-free performance ([24ee73a](https://github.com/AndyW98/stillwater/commit/24ee73a3bb1ee7826b0f407e29064f5d79192b6f))
* **reader:** add stroke and partial eraser modes ([a312745](https://github.com/AndyW98/stillwater/commit/a312745cf0304fdfd6240e5ef1c590cf31fa6fa9))
* **reader:** turn pages with a Bluetooth pedal or keyboard ([f5626b2](https://github.com/AndyW98/stillwater/commit/f5626b2215d2d63106e5019849e53defa13f54d3))
* **score:** edit every note, measure and score setting from panels ([7e0e8a0](https://github.com/AndyW98/stillwater/commit/7e0e8a034109fb2a967adfd3db4e046c6e98f6c8)), closes [#73](https://github.com/AndyW98/stillwater/issues/73)
* **score:** edit score settings, note properties and measures in the model ([cf16686](https://github.com/AndyW98/stillwater/commit/cf16686a74e8fe3f0d1d4b7eb9f571363703b941))

### Bug fixes

* **ai:** warn before sending an API key over plain http ([4c94b6f](https://github.com/AndyW98/stillwater/commit/4c94b6f953b3d628b9dc5b8b9d9186fcf12d9a91))
* **backup:** refuse backup entries with unsafe file ids ([ff63590](https://github.com/AndyW98/stillwater/commit/ff6359079c80a78a3e6cb58d3b537f3054537786))
* **lock:** time the app lock with the elapsed-time clock ([ec5b3bb](https://github.com/AndyW98/stillwater/commit/ec5b3bbe450addd01f67e152d497aec234477d74))
* **reader:** keep ink where it was drawn when the pen lifts ([f622074](https://github.com/AndyW98/stillwater/commit/f622074f1d6ec46f370ead420baceca9a626cda4)), closes [#61](https://github.com/AndyW98/stillwater/issues/61)
* **reader:** undo a whole rub of the eraser in one step ([2b397fc](https://github.com/AndyW98/stillwater/commit/2b397fc86231074828df79a89251d78bf8e9c23e)), closes [#62](https://github.com/AndyW98/stillwater/issues/62)
* **score:** retry when the AI provider is busy, and say what it said ([3a7add4](https://github.com/AndyW98/stillwater/commit/3a7add4e552273e0b9389f760d1aad1a3e325ffd)), closes [#71](https://github.com/AndyW98/stillwater/issues/71)
* **score:** select the note you tap, by its position in the measure ([b107284](https://github.com/AndyW98/stillwater/commit/b10728484e30e7dd19dee43a3657b96fdd621627)), closes [#72](https://github.com/AndyW98/stillwater/issues/72)

## [2.5.0](https://github.com/AndyW98/stillwater/compare/v2.4.2...v2.5.0) (2026-12-01)

### Features

* **library:** open files in Stillwater on tap, and in other apps only with Open with ([0ca9db7](https://github.com/AndyW98/stillwater/commit/0ca9db7e41272385d8d5bb1c1b5bd8d1f6da5da3))
* **score:** add a MusicXML editing model ([e220927](https://github.com/AndyW98/stillwater/commit/e220927f5cdbac24f4aa771be7c969fa09dd309e))
* **score:** fix notes in the score viewer and save them as versions ([447152c](https://github.com/AndyW98/stillwater/commit/447152c43e3c2970188ddf412a6400753bf001ce))

## [2.4.2](https://github.com/AndyW98/stillwater/compare/v2.4.1...v2.4.2) (2026-12-01)

### Bug fixes

* **score:** treat .musicxml files as MusicXML even when Android calls them XML ([84d0c04](https://github.com/AndyW98/stillwater/commit/84d0c0441f7d32b540e439833a28e04cf9da76dc))

## [2.4.1](https://github.com/AndyW98/stillwater/compare/v2.4.0...v2.4.1) (2026-12-01)

### Bug fixes

* **score:** show MusicXML in Stillwater instead of handing it to catch-all apps ([ce7ad0e](https://github.com/AndyW98/stillwater/commit/ce7ad0e14d9efd35797874ce1b49d33400a5db38))

## [2.4.0](https://github.com/AndyW98/stillwater/compare/v2.3.0...v2.4.0) (2026-12-01)

### Features

* **score:** add the engine that turns sheet music into MusicXML drafts ([3b84415](https://github.com/AndyW98/stillwater/commit/3b844153856f8cfd005f85406c2108bf1dc1d346))
* **score:** convert a PDF score to a MusicXML draft from the reader ([21c8904](https://github.com/AndyW98/stillwater/commit/21c890493bbf2976a8f535c1975015c6abea8951))
* **score:** convert a photo or camera shot of sheet music to MusicXML ([3f1d5f3](https://github.com/AndyW98/stillwater/commit/3f1d5f304aa64462e76cc05b7c59b081bbecbe86))
* **score:** open a converted draft in a notation app ([abce954](https://github.com/AndyW98/stillwater/commit/abce9542215769aab16e9e586fdcdffdb47d278e))
* **score:** show MusicXML in Stillwater when no notation app can open it ([2dfac56](https://github.com/AndyW98/stillwater/commit/2dfac569cb6cb3f5722fc01e7a8ae87447c42223)), closes [#48](https://github.com/AndyW98/stillwater/issues/48)

## [2.3.0](https://github.com/AndyW98/stillwater/compare/v2.2.0...v2.3.0) (2026-12-01)

### Features

* **ai:** connect to OpenRouter, Gemini, ChatGPT or Claude in a few taps ([6364b47](https://github.com/AndyW98/stillwater/commit/6364b47a42227750370e9772db8f57c0de3932f9)), closes [#70](https://github.com/AndyW98/stillwater/issues/70) [#69](https://github.com/AndyW98/stillwater/issues/69)

## [2.2.0](https://github.com/AndyW98/stillwater/compare/v2.1.1...v2.2.0) (2026-11-30)

### Features

* **ai:** chat with a model on the phone ([57c01e2](https://github.com/AndyW98/stillwater/commit/57c01e279ada0d20029e4d926a782d7974193e29))
* **ai:** pick an on-device voice from a list and test it ([b74e7ef](https://github.com/AndyW98/stillwater/commit/b74e7ef0c1a28099fb5ffa196317eb83d717e585))
* **ai:** read chats and notes aloud on device ([0562c1a](https://github.com/AndyW98/stillwater/commit/0562c1a7095571aee64ac6629cd3dee1792d4af2))
* **ai:** read replies aloud as they stream ([6cac0d4](https://github.com/AndyW98/stillwater/commit/6cac0d41dccd9662309721ce30de8b929106ff86))
* **ai:** show a live waveform while listening and speaking ([a332ede](https://github.com/AndyW98/stillwater/commit/a332ede5a1be97a464ea06f1cebef8023768c18a))
* **ai:** talk with the assistant hands-free ([0360dd8](https://github.com/AndyW98/stillwater/commit/0360dd8a0cbabe6644a0768baa8bd8c3fb6525d9))
* **backup:** save backups as one compressed file ([9e738ce](https://github.com/AndyW98/stillwater/commit/9e738ce829f0c85b9ca7028c4626498ca9aef233))
* **settings:** organise settings into pages ([a2428f2](https://github.com/AndyW98/stillwater/commit/a2428f2d0daca40f78b32890932f448e35e654a0))
* **ui:** show progress inside action buttons ([037f994](https://github.com/AndyW98/stillwater/commit/037f9948a4e2ff305204a52fac3b3a258c821bba))

### Bug fixes

* **ai:** pick the smaller chat model below 8 GB of RAM ([d243bca](https://github.com/AndyW98/stillwater/commit/d243bca5ef048ecd50422ff30af6e30217ae81cd))
* **backup:** free restored media once it is in the library ([6977607](https://github.com/AndyW98/stillwater/commit/69776074820d47bfb071f493621b3bf5310c2ec9))

## [2.1.1](https://github.com/AndyW98/stillwater/compare/v2.1.0...v2.1.1) (2026-11-30)

### Bug fixes

* **ai:** verify Whisper downloads and release cancelled models ([e96a80a](https://github.com/AndyW98/stillwater/commit/e96a80a9f95b677b93ca3ffe8488fea543d9b15e))

## [2.1.0](https://github.com/AndyW98/stillwater/compare/v2.0.1...v2.1.0) (2026-11-30)

### Features

* **ai:** speak to the assistant on the phone ([ad2d560](https://github.com/AndyW98/stillwater/commit/ad2d560c931351216e9b0de7735dc128612c0964))
* **ai:** transcribe recordings on the phone ([c6ed46e](https://github.com/AndyW98/stillwater/commit/c6ed46ef2b5ae37c1f7f47b183ac5700d9bc6e5e))
* **settings:** list open-source licences of on-device AI ([c85053d](https://github.com/AndyW98/stillwater/commit/c85053d5c32c2041016d8eab84a8976e6e7fefdb))

## [2.0.1](https://github.com/AndyW98/stillwater/compare/v2.0.0...v2.0.1) (2026-11-30)

### Bug fixes

* **isolation:** decode 24- and 32-bit audio for isolation ([5c59d21](https://github.com/AndyW98/stillwater/commit/5c59d21fb86b84f82af119bd8de394adb8590e52))
* **isolation:** delete model data with the rest of the AI data ([9af8566](https://github.com/AndyW98/stillwater/commit/9af856677b493316292292843593939dc93dd188))
* **isolation:** pause for recordings and isolate one part at a time ([e7febd0](https://github.com/AndyW98/stillwater/commit/e7febd07bd7397234a237bf0dc4c07c90315f141))
* **isolation:** resume a short model download and check the config file ([00f6448](https://github.com/AndyW98/stillwater/commit/00f6448cf1d23490b674ca1f0d7908d16401e2ec))
* **isolation:** update the set-up notification in place ([b580a09](https://github.com/AndyW98/stillwater/commit/b580a096d9909bf148ed6c9105678e26faa6c7c5))
* **reader:** queue recordings as video like their parts ([0b43c97](https://github.com/AndyW98/stillwater/commit/0b43c97173bd2f36d0b9a0e7a81cfd195bb7048e))

### Performance

* **isolation:** load only the chosen instrument ([5ac1ecc](https://github.com/AndyW98/stillwater/commit/5ac1ecc2ae738c317adf90bc0338c274142a043c))

## [2.0.0](https://github.com/AndyW98/stillwater/compare/v1.15.0...v2.0.0) (2026-11-30)

### ⚠ BREAKING CHANGES

* **peer:** update Stillwater on every device together.

Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>
Claude-Session: https://claude.ai/code/session_011PQ9DUX4c4xstPYnRhDMrx

### Refactoring

* **peer:** drop the legacy video API and old-peer fallbacks ([9e35f53](https://github.com/AndyW98/stillwater/commit/9e35f53e408265801a13d3eaba2750267561f54c))

## [1.15.0](https://github.com/AndyW98/stillwater/compare/v1.14.0...v1.15.0) (2026-11-30)

### Features

* **ai:** set up on-device models from AI settings ([ceda092](https://github.com/AndyW98/stillwater/commit/ceda092ec131f56b6f869be54fd9405dc4796b1c))
* **isolation:** isolate a part from the player ([13f8e73](https://github.com/AndyW98/stillwater/commit/13f8e731147ef6e3cbe547b567343f4f9476018a))
* **isolation:** set up the separation model on the phone and use it ([6fb10b0](https://github.com/AndyW98/stillwater/commit/6fb10b024483abc33785baff9e83a6883e879d9a))

## [1.14.0](https://github.com/AndyW98/stillwater/compare/v1.13.0...v1.14.0) (2026-11-30)

### Features

* **isolation:** convert MVSep's public checkpoint to GGUF on the phone ([84a79df](https://github.com/AndyW98/stillwater/commit/84a79df19cb294c8b9f45c0cfa801176f7050ce3))
* **isolation:** separate a part with MVSep on device ([2c87626](https://github.com/AndyW98/stillwater/commit/2c8762697725cf2dfc0692479a0dfba3538ea603))

## [1.13.0](https://github.com/AndyW98/stillwater/compare/v1.12.0...v1.13.0) (2026-11-30)

### Features

* **isolation:** add isolated parts to the library, linked to their recording ([76c7069](https://github.com/AndyW98/stillwater/commit/76c7069630549546a8cf1ac97372596dbf1d4faf))
* **isolation:** add PCM resampling, chunking and crossfade ([693764c](https://github.com/AndyW98/stillwater/commit/693764ce3e62fcfd3391818b3297335484b53324))
* **isolation:** add resumable part isolation over separator and codec ports ([88117bd](https://github.com/AndyW98/stillwater/commit/88117bd4a42aeff87381965309d3849445f1706e))
* **isolation:** decode and encode audio with Android media codecs ([ed92b46](https://github.com/AndyW98/stillwater/commit/ed92b462e07a2daf520c9e3b13e5b8eaa93ee3a6))
* **isolation:** run part isolation as a resumable background job ([4d4e6b1](https://github.com/AndyW98/stillwater/commit/4d4e6b1082e9196f1ddbb2530027bd21d7afcbcc))

### Bug fixes

* **isolation:** keep resampled audio in sync across decoder buffers ([fb5d345](https://github.com/AndyW98/stillwater/commit/fb5d3454b04c3d8ad06e28f3e55303bd5428240d))
* **isolation:** keep the isolated part until ingest copies it, and resume after system stops ([e6dcef3](https://github.com/AndyW98/stillwater/commit/e6dcef3ad1755e110b68f4f990e0f6fb66ec43db))

## [1.12.0](https://github.com/AndyW98/stillwater/compare/v1.11.0...v1.12.0) (2026-11-30)

### Features

* **ai:** add focused chat and visible message context ([90d1920](https://github.com/AndyW98/stillwater/commit/90d19204c0384d028c8bdc406d572978bd5bf25e))
* **ai:** add searchable chat history and conversation branching ([2a6d47b](https://github.com/AndyW98/stillwater/commit/2a6d47b8755409fac1d950cc248a260d3ecd34e7))

## [1.11.0](https://github.com/AndyW98/stillwater/compare/v1.10.0...v1.11.0) (2026-11-30)

### Features

* add Markdown notes as a file kind with text versions ([34897af](https://github.com/AndyW98/stillwater/commit/34897af5bc1a394f2d2453ea19061054e89c1a0b)), closes [#7](https://github.com/AndyW98/stillwater/issues/7)
* view and edit Markdown notes, saving each edit as a version ([dba2261](https://github.com/AndyW98/stillwater/commit/dba226137e320ca06f71d143699a33391d9a8627)), closes [#4](https://github.com/AndyW98/stillwater/issues/4) [#3](https://github.com/AndyW98/stillwater/issues/3) [#7](https://github.com/AndyW98/stillwater/issues/7)

## [1.10.0](https://github.com/AndyW98/stillwater/compare/v1.9.0...v1.10.0) (2026-11-30)

### Features

* **ai:** open the browser on a configurable home page and keep its tab visible ([dcb4aed](https://github.com/AndyW98/stillwater/commit/dcb4aed94a460296a5a3f69e15f9954c8153f308)), closes [#17](https://github.com/AndyW98/stillwater/issues/17)

## [1.9.0](https://github.com/AndyW98/stillwater/compare/v1.8.0...v1.9.0) (2026-11-29)

### Features

* **ai:** let approved Python scripts make web requests ([1142cdb](https://github.com/AndyW98/stillwater/commit/1142cdb9fd5d5ea833da45f00813473fdc5f0776))

### Bug fixes

* **ai:** use standard speech control icons ([d630045](https://github.com/AndyW98/stillwater/commit/d63004575bf3fc904ee913dfa7ba31b99ff28478))

## [1.8.0](https://github.com/AndyW98/stillwater/compare/v1.7.0...v1.8.0) (2026-11-29)

### Features

* **reader:** draw on PDFs and save versions ([ba43396](https://github.com/AndyW98/stillwater/commit/ba43396460dbc055610907cf00506c79e9145fa4))
* **reader:** print the chosen version ([c6ce37e](https://github.com/AndyW98/stillwater/commit/c6ce37e52ed5739a60278c1a43bceff1dfab8cc8))
* **reader:** record yourself while playing ([ff59a73](https://github.com/AndyW98/stillwater/commit/ff59a73e68b5241a4094d00f591c909ea4710b60))
* **versions:** keep a version tree for library files ([bc774ac](https://github.com/AndyW98/stillwater/commit/bc774acf62f202e3a99b3f3778fe6733e2935203))
* **versions:** share versions with your other devices and back them up ([55bd27f](https://github.com/AndyW98/stillwater/commit/55bd27fc5d9e02b1fff73a988a9134eb96821ebf))
* **versions:** store PDF ink as layers over the original ([c18bba2](https://github.com/AndyW98/stillwater/commit/c18bba2056233af36768d7bc08a299804130c67e))

### Bug fixes

* **reader:** erase saved ink and never lose a drawing silently ([1d28efa](https://github.com/AndyW98/stillwater/commit/1d28efae5318b7fbc233fa935a7b7e36ad7f5aa0))
* **reader:** keep unsaved ink on screen when saving fails ([9b72152](https://github.com/AndyW98/stillwater/commit/9b72152a11f68f60ebfe70ad9b5ca696cc542245))
* **versions:** skip offline peers when choosing the default ([7e79559](https://github.com/AndyW98/stillwater/commit/7e79559c85bde9f0fd7135bd725b8f56b8fd6c17))
* **versions:** version the ink file format and reject damaged files ([92c7c67](https://github.com/AndyW98/stillwater/commit/92c7c67204f7bb66ae5e5338622894e64f36b6ff))

## [1.7.0](https://github.com/AndyW98/stillwater/compare/v1.6.0...v1.7.0) (2026-11-29)

### Features

* **settings:** add a debug mode with browser details ([3ab8383](https://github.com/AndyW98/stillwater/commit/3ab8383d255f826fc2fc3c2e8595ab0715cd0e12)), closes [#17](https://github.com/AndyW98/stillwater/issues/17)

## [1.6.0](https://github.com/AndyW98/stillwater/compare/v1.5.0...v1.6.0) (2026-11-28)

### Features

* **ai:** add a clean-session browser for the assistant ([dafd1c9](https://github.com/AndyW98/stillwater/commit/dafd1c931e51cd57e568eb07f496b46c2e5fb5af))
* **ai:** approve browser actions per site; drop DuckDuckGo scraping ([43f6d4a](https://github.com/AndyW98/stillwater/commit/43f6d4aa980700384c791bae378d7b6ebf3581fc))
* **ai:** let the assistant add links to the download queue ([b16ecfe](https://github.com/AndyW98/stillwater/commit/b16ecfee8f2f2d1c21796a4399759044c12160e5))
* **ai:** let the assistant browse, read and click with approval ([77d9517](https://github.com/AndyW98/stillwater/commit/77d951725699293006d53e90a7a22319027a0fe3))
* **ai:** show the assistant browser beside your files ([539e141](https://github.com/AndyW98/stillwater/commit/539e1414f85ed8f18e98afdd745b0209b0735a8c))

### Bug fixes

* **ai:** bind browser actions to the visible document ([cf39f75](https://github.com/AndyW98/stillwater/commit/cf39f75557a8c899a7bef8655da7b06ac1ce258d))
* **ai:** finish the owner's sign-in after hand-back and keep element numbers steady ([ce9ceae](https://github.com/AndyW98/stillwater/commit/ce9ceae38f065661c344169786c63c64d2caf2a5))
* **ai:** keep site matching for hosts with ports and paths ([8b82df6](https://github.com/AndyW98/stillwater/commit/8b82df6dfe64e4b51cda9e990dab6669bd87662f))
* **ai:** keep the assistant's browser from leaking typed values or trusting page-reported state ([72ffa10](https://github.com/AndyW98/stillwater/commit/72ffa10f82a05c2949417b5689875d79b4b0aa56))
* **ai:** let the owner's own logins through the assistant browser ([093851b](https://github.com/AndyW98/stillwater/commit/093851b77e7fd970475893f430c5a44944286eff))
* **ai:** match IPv6 sites in approval rules ([2febf01](https://github.com/AndyW98/stillwater/commit/2febf0181baaaba7ed4b0d71aa9ff344aac53042))
* **ai:** match sites the same way everywhere approvals are checked ([3fe3f73](https://github.com/AndyW98/stillwater/commit/3fe3f73339703db7989ad86b97d6724de061aec1))
* **ai:** never act on a page the assistant hasn't seen yet ([5cbff30](https://github.com/AndyW98/stillwater/commit/5cbff3016617ec6c43196019019a7ff73af37776))
* **ai:** preserve owner logins and block stale browser actions ([41451eb](https://github.com/AndyW98/stillwater/commit/41451eb8561353bfb4f2ff679beb8c800b8a1751))
* **ui:** put the folders sidebar toggle on the sidebar and round the panels consistently ([256e9f3](https://github.com/AndyW98/stillwater/commit/256e9f3fbb5cb6f684102463f67ca6feec498922))

## [1.5.0](https://github.com/AndyW98/stillwater/compare/v1.4.0...v1.5.0) (2026-11-28)

### Features

* **ai:** add an assistant workspace and plugins ([5297817](https://github.com/AndyW98/stillwater/commit/5297817b94c31f3505272594e52cd2b989bb32b9))

## [1.4.0](https://github.com/AndyW98/stillwater/compare/v1.3.0...v1.4.0) (2026-11-28)

### Features

* **ai:** add model discovery, voice calls, and video context ([2eef7df](https://github.com/AndyW98/stillwater/commit/2eef7df2005c534ddd2bfac687e7dc4b0b7a80d9))

## [1.3.0](https://github.com/AndyW98/stillwater/compare/v1.2.0...v1.3.0) (2026-11-28)

### Features

* **ai:** add AI settings switch and storage ([6ae5219](https://github.com/AndyW98/stillwater/commit/6ae5219adfcdbfc0e3b3d5b7d78a8fbefd3ae68b))
* **ai:** chat with the assistant about what you're viewing ([5b8b12a](https://github.com/AndyW98/stillwater/commit/5b8b12affb8564185182a5a4154d43303b74e8a3))
* **ai:** configure AI connections in Settings ([c832a05](https://github.com/AndyW98/stillwater/commit/c832a050c4516d7620c8fcbe6991a10459e60331))
* **ai:** encrypt API keys at rest ([a66118b](https://github.com/AndyW98/stillwater/commit/a66118b250ccd087605e8759452b136287558790))
* **ai:** run AI actions behind approvals ([f4fa0e3](https://github.com/AndyW98/stillwater/commit/f4fa0e300a4a4db522890c58fc158835830ffdd8))
* **ai:** talk to OpenAI-compatible servers ([1c3e2d8](https://github.com/AndyW98/stillwater/commit/1c3e2d820b287021375516287687fa019db3a9ec))

### Bug fixes

* **ai:** harden model streams and verify backup privacy ([28daf03](https://github.com/AndyW98/stillwater/commit/28daf0327f5fd3b0590d2060f5e345463dd7cd2f))
* **ai:** never drop streamed reply chunks ([fc048d2](https://github.com/AndyW98/stillwater/commit/fc048d275ff8d300d55fc345e88b0905663a5093))
* **ai:** never store the key set unencrypted ([7b845d5](https://github.com/AndyW98/stillwater/commit/7b845d5ece299cf16476d5973a913afa9b298cba))
* **ai:** store only an encrypted key set ([1db9d59](https://github.com/AndyW98/stillwater/commit/1db9d59721933c9fcc41289133ec5dd8b3709676))

## [1.2.0](https://github.com/AndyW98/stillwater/compare/v1.1.0...v1.2.0) (2026-11-28)

### Features

* add PDFs and other files to the library ([e38f4dd](https://github.com/AndyW98/stillwater/commit/e38f4ddb6352036c8b61e2b252e3273c13e2a20c))
* **backup:** include PDFs and other files in backups ([02932f6](https://github.com/AndyW98/stillwater/commit/02932f6da79be677c12514f9c0b80ed3c2f4d469))
* **library:** show PDFs and other files with their own badges and filter ([166722f](https://github.com/AndyW98/stillwater/commit/166722f4b0a00ecaa74ed63c79c7c184133570af))
* **peers:** download a peer's PDF or other file on its own ([cf6a487](https://github.com/AndyW98/stillwater/commit/cf6a4870b89edf6480dd73ee4ff22c11e91d5995))
* **peers:** share PDFs and other files between devices ([6768c07](https://github.com/AndyW98/stillwater/commit/6768c078f6595e4fde2a317be73a03b03df67525))
* **reader:** read PDFs in Stillwater ([bfdaf1e](https://github.com/AndyW98/stillwater/commit/bfdaf1e36e7689835074bd91c277898b985b47b9))

### Bug fixes

* **backup:** count restored files, not videos ([cbd9f97](https://github.com/AndyW98/stillwater/commit/cbd9f9762862fcac233f6efe04b516fa828f7b64))
* **backup:** say how many files were copied in the backup summary ([1555fb4](https://github.com/AndyW98/stillwater/commit/1555fb4d12c71914c7c99d0c76f0ba20b288c50b))
* keep peer and generic-typed videos as videos ([355eaa7](https://github.com/AndyW98/stillwater/commit/355eaa73360c173de6383d9c5ec9e8e349d53e09))
* **library:** trust a video or PDF extension over an unrelated MIME type ([11e6dbb](https://github.com/AndyW98/stillwater/commit/11e6dbba5a4755f86fdd15a31d3e82aca497dc9a))
* **peers:** never expose peer PDF copies through the file provider ([56242f3](https://github.com/AndyW98/stillwater/commit/56242f359e752e6e06366c278d9b6c55fb89b42a))
* **player:** send a file that turns out to be a PDF to the reader ([c69e622](https://github.com/AndyW98/stillwater/commit/c69e62260d5703db56976d91d267c2615a48f604))
* **watch:** don't import old PDFs from folders watched before the upgrade ([9b205ef](https://github.com/AndyW98/stillwater/commit/9b205ef10e9a37e9ae552440a499cc4bab7c79c0))

## [1.1.0](https://github.com/AndyW98/stillwater/compare/v1.0.1...v1.1.0) (2026-11-28)

### Features

* find videos on third-party pages and keep yt-dlp up to date ([c53f008](https://github.com/AndyW98/stillwater/commit/c53f008524bc1d48d10cde1dc8ffbf1e21731dd7))

## [1.0.1](https://github.com/AndyW98/stillwater/compare/v1.0.0...v1.0.1) (2026-11-28)

### Bug fixes

* **release:** keep the repository name in changelog links ([81a3c55](https://github.com/AndyW98/stillwater/commit/81a3c55dc1cd06aa0cb265e35c459d805b2ca04b))

## 1.0.0 (2026-11-28)

### Features

* show the app version in Settings and sign release builds ([767bead](https://github.com/AndyW98/[secure]/commit/767bead843805d96ea180775b56dbaa19d874cb8))
