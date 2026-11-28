# Changelog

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
