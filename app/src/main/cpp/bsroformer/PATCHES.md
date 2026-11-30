# Vendored BSRoformer.cpp

- Upstream: [BSRoformer.cpp](https://github.com/chenmozhijin/BSRoformer.cpp) (MIT, see `LICENSE`) at revision `a7b9625f0f4146cacf3c46080d1139833cd4d4c2`.
- Vendored: `src/` and `include/` and `LICENSE` only (no CLI, tests, scripts or `third_party/dr_libs`).
  `src/audio.cpp` and `include/bs_roformer/audio.h` are kept as upstream but not compiled (they need dr_libs;
  the app decodes audio itself).
- ggml: fetched by `../stems/CMakeLists.txt` (`FetchContent`) at `bb877c0c51f38c52ee2d5e41d58e3d0c20f3fed4`
  (ggml 1.1.1, 2026-11-26) from `https://github.com/ggml-org/ggml.git`. Upstream's CI clones ggml's
  `master` unpinned; this commit was current when the engine was vendored and builds the engine unchanged.
  CPU backend only, static, `GGML_OPENMP=OFF` (ggml's own thread pool; upstream's optional `USE_OPENMP`
  pragmas in the STFT code stay undefined, so that code runs single-threaded per pipeline stage).

Every change is marked `Stillwater patch` in the source. To re-vendor: copy the upstream files, then
re-apply the changes below (diff against the upstream revision to see them exactly).

## 1. Compute only one selected stem

The 53-stem model runs one mask-estimator MLP stack per stem and band; the app needs one stem, so the
other 52 are skipped entirely (graph build and compute).

- `src/model.h`, `src/model.cpp`: `BSRoformer::SetSelectedStem(int)` (`-1` = all stems, the upstream
  behaviour; out-of-range values throw `std::out_of_range`), `GetSelectedStem()`, and
  `GetNumOutputStems()` (1 when a stem is selected, else `GetNumStems()`).
  `BuildMaskEstimatorGraph` loops over `[selected, selected + 1)` instead of `[0, num_stems)`, so the mask
  output tensor is `[total_out_dim, 1, n_frames, batch]`.
- `src/inference.cpp` `PostProcessAndISTFT`: uses `GetNumOutputStems()` for the mask layout stride and the
  number of output stems.
- `include/bs_roformer/inference.h`, `src/inference.cpp`: `Inference::SetStem(int)` / `GetStem()`; changing
  the selection clears the graph cache (cached graphs were built for the previous selection).
  `Process()` then returns a single stem.

On its own this only skips compute: all weights are still loaded. Patch 6 also skips loading them.

## 2. Configurable thread count

- `BSRoformer::SetNumThreads(int)` → `ggml_backend_cpu_set_n_threads` (CPU backend only);
  `Inference::SetThreads(int)` forwards to it. Upstream uses ggml's default.

## 3. Cancellation inside a graph compute

- `Inference::Process()` installs the cancel callback as the CPU backend's abort callback
  (`ggml_backend_cpu_set_abort_callback`) for the duration of the call and removes it however the call
  ends. Upstream only polls the callback between chunks, and one 20 s chunk can take minutes on a phone.
  An aborted compute surfaces as the existing "GGML graph compute failed" exception.

## 4. Mobile memory and error handling

- `src/inference.cpp`: the graph metadata context (`no_alloc`) is sized from
  `ggml_tensor_overhead()` × 2 × capacity + `ggml_graph_overhead_custom(capacity)` instead of a fixed
  1 GiB (`ggml_init` mallocs that whole size up front even with `no_alloc`; it can't be reserved in a 32-bit
  process and is wasteful on phones).
- `RunInference`: a graph that can't be built or allocated throws `std::runtime_error` instead of returning
  silently (which made `Process()` return no stems).

## 5. One chunk is both first and last

- `src/inference.cpp` `ProcessOverlapAddPipelined`: the "last chunk" window adjustment is `if`, not
  `else if`, so a call that fits in one chunk keeps full weight at its end instead of fading its last
  10 % towards zero (upstream, and the Python `demix_track` it copies, zero the final sample then).
  Only single-chunk calls change. The app calls `Process()` with one chunk per window (chunk size = the
  window, overlap 1: see `jni/stem_engine_jni.cpp`), since it crossfades its own overlapping windows.

## 6. Load only the chosen stem's mask estimator

The other 52 stems' mask estimators are about 95 % of the 53-stem model's weights (roughly 700 of 733 MB
as `q8_0`), so loading them all costs memory a phone may not have.

- `src/model.h`, `src/model.cpp`: `BSRoformer::Initialize(path, load_stem = -1)`. With `load_stem >= 0`,
  `LoadWeights` copies the GGUF's tensor metadata into a new `no_alloc` context without the other stems'
  `mask_est.<k>.*` tensors before the backend buffer is allocated, so they are neither allocated nor read,
  and selects `load_stem`. `SetSelectedStem` then refuses any other stem (`std::invalid_argument`).
- Shape lookups that read stem 0's tensors (the MLP layer probe in `LoadWeights` and the band output
  sizes in `BuildMaskEstimatorGraph`) read the loaded stem's instead (`ShapeStem()`); every stem's
  estimator has the same shapes.
- `include/bs_roformer/inference.h`, `src/inference.cpp`: `Inference(path, load_stem = -1)` forwards it.
  `jni/stem_engine_jni.cpp` passes the stem the app asked for, so `StemEngine.open` takes the stem and
  `GgufStemSeparator` opens the engine in `prepare()`, once it knows the instrument (another instrument
  reopens it).

## 7. Checked weight reads

- `src/model.cpp` `LoadWeights`: upstream ignores the results of `fseek` and `fread`, so a short or damaged
  file uploads garbage. Each tensor's range is checked against the file size and both calls' results
  are checked; a failure throws `std::runtime_error`. A model whose (loaded stem's) mask estimator has no
  MLP layers also throws at load instead of failing at the first separation.
- Not covered: `ggml`/`gguf` `GGML_ASSERT`s on malformed metadata still abort the process. The app
  only accepts files that start with the GGUF magic and checks the stem count and sample rate after
  loading.
