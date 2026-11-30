"""Throwaway spike: AudioSep (ailia ONNX) isolating clarinet from Bach10 mixes. Pre/post-processing follows
ailia's audiosep.py (MIT, adapted from Audio-AGI/AudioSep)."""
import glob, json, math, os, subprocess, sys, time
import numpy as np, librosa, soundfile as sf, onnxruntime as ort
from transformers import RobertaTokenizer

S = sys.argv[1]
DL, OUT = f"{S}/dl", f"{S}/out"
SR = 32000
THREADS = int(os.environ.get("THREADS", "4"))

def session(name):
    o = ort.SessionOptions(); o.intra_op_num_threads = THREADS; o.log_severity_level = 3
    return ort.InferenceSession(f"{DL}/{name}", o, providers=["CPUExecutionProvider"])

def stft(x):
    D = librosa.stft(x, n_fft=2048, hop_length=320, win_length=2048, window="hann", center=True, pad_mode="reflect")
    mag = np.clip(D.real**2 + D.imag**2, 0, np.inf) ** 0.5
    safe = np.where(mag == 0, 1, mag)
    return mag, D.real / safe, D.imag / safe          # (freq, time)

def preprocess(mag):                                    # mag: (1,1,time,freq)
    m = np.transpose(mag, (0, 3, 2, 1))
    m = (m - m.mean(axis=(2, 3), keepdims=True)) / (m.std(axis=(2, 3), keepdims=True) + 1e-5)
    m = np.transpose(m, (0, 3, 2, 1))
    p = math.ceil(m.shape[2] / 32) * 32 - m.shape[2]
    m = np.pad(m, ((0, 0), (0, 0), (0, p), (0, 0)))
    return m[:, :, :, : m.shape[-1] - 1].astype(np.float32)

def separate(sep, query, wav):
    mag, cos, sin = stft(wav)
    mag, cos, sin = (a.T[None, None] for a in (mag, cos, sin))   # (1,1,time,freq)
    out = sep.run(None, {"query": query, "mag": preprocess(mag)})[0][:, :, : mag.shape[2], :]
    sig = lambda x: 1 / (1 + np.exp(-x))
    mm, mr, mi = sig(out[0, 0]), np.tanh(out[0, 1]), np.tanh(out[0, 2])
    ph = np.exp(1j * np.angle(mr + 1j * mi))
    mc, ms = ph.real, ph.imag
    oc = cos[0, 0] * mc - sin[0, 0] * ms
    os_ = sin[0, 0] * mc + cos[0, 0] * ms
    om = mag[0, 0] * mm
    Y = (om * oc + 1j * om * os_).astype(np.complex64).T
    return librosa.istft(Y, n_fft=2048, hop_length=320, win_length=2048, window="hann", center=True, length=len(wav))

def separate_chunked(sep, query, wav, chunk_s=10, overlap_s=1):
    """Overlap-add over fixed chunks, as the app would do for long recordings."""
    n, hop, ov = len(wav), chunk_s * SR, overlap_s * SR
    out, w = np.zeros(n), np.zeros(n)
    start = 0
    while start < n:
        end = min(start + hop + ov, n)
        seg = separate(sep, query, wav[start:end])
        fade = np.ones(end - start)
        k = min(ov, end - start)
        if start > 0: fade[:k] = np.linspace(0, 1, k)
        if end < n: fade[-ov:] = np.linspace(1, 0, ov)
        out[start:end] += seg * fade; w[start:end] += fade
        start += hop
        if n - start <= ov: break   # the last overlap is already covered
    return out / np.maximum(w, 1e-8)

def si_sdr(est, ref):
    ref = ref - ref.mean(); est = est - est.mean()
    a = np.dot(est, ref) / (np.dot(ref, ref) + 1e-12)
    t = a * ref; e = est - t
    return float(10 * np.log10((np.dot(t, t) + 1e-12) / (np.dot(e, e) + 1e-12)))

def room(seed=0, rt60=1.2):
    """Synthetic concert-hall impulse response: direct sound + exponentially decaying noise."""
    rng = np.random.default_rng(seed)
    n = int(rt60 * SR)
    t = np.arange(n) / SR
    ir = rng.standard_normal(n) * np.exp(-6.9 * t / rt60) * 0.08
    ir[0] = 1.0
    ir[: int(0.01 * SR)][1:] = 0                         # 10 ms gap before reflections
    return ir

def phone(x, ir, tag):
    """Hall + small noise + AAC 128 kbps round trip, like a phone recording from the audience."""
    y = np.convolve(x, ir)[: len(x)]
    y = y + np.random.default_rng(1).standard_normal(len(y)) * 10 ** (-55 / 20) * np.abs(y).max()
    y = y / (np.abs(y).max() + 1e-9) * 0.9
    src, aac, back = f"{OUT}/_{tag}.wav", f"{OUT}/_{tag}.m4a", f"{OUT}/_{tag}_dec.wav"
    sf.write(src, y, SR)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", src, "-c:a", "aac", "-b:a", "128k", aac], check=True)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", aac, "-ar", str(SR), "-ac", "1", back], check=True)
    z, _ = sf.read(back)
    for f in (src, aac, back): os.remove(f)
    z = np.pad(z, (0, max(0, len(x) - len(z))))[: len(x)]
    return z

def main():
    tok = RobertaTokenizer(f"{DL}/tokenizer/vocab.json", f"{DL}/tokenizer/merges.txt")
    t0 = time.time(); text = session("audiosep_text.onnx"); sep = session("audiosep_resunet.onnx"); load_s = time.time() - t0
    prompts = ["clarinet", "saxophone", "violin", "bassoon"]
    queries, enc_s = {}, []
    for p in prompts:
        k = dict(tok(p, return_tensors="np", padding=True))
        t0 = time.time()
        queries[p] = text.run(None, {"input_ids": k["input_ids"].astype(np.int64), "attention_mask": k["attention_mask"].astype(np.int64)})[0].astype(np.float32)
        enc_s.append(time.time() - t0)
    ir = room()
    rows, sep_time, audio_s = [], 0.0, 0.0
    pieces = sorted(glob.glob(f"{DL}/bach/repo/[0-9][0-9]-*"))
    for i, d in enumerate(pieces):
        name = os.path.basename(d)
        stems = {inst: librosa.load(f"{d}/{name}-{f}.wav", sr=SR, mono=True)[0]
                 for inst, f in [("clarinet", "clarinet"), ("saxophone", "saxphone"), ("violin", "violin"), ("bassoon", "bassoon")]}
        n = min(len(v) for v in stems.values())
        stems = {k: v[:n] for k, v in stems.items()}
        mix = sum(stems.values())
        conds = {"clean": (mix, stems["clarinet"])}
        if i < 4:   # phone-style on a few pieces
            pm = phone(mix, ir, name)
            conds["phone"] = (pm, np.convolve(stems["clarinet"], ir)[:n])
        for cond, (x, ref) in conds.items():
            t0 = time.time(); est = separate_chunked(sep, queries["clarinet"], x); dt = time.time() - t0
            sep_time += dt; audio_s += n / SR
            row = {"piece": name, "cond": cond, "seconds": round(n / SR, 1), "proc_s": round(dt, 2),
                   "mix_sisdr": round(si_sdr(x, ref), 1), "clarinet_sisdr": round(si_sdr(est, ref), 1)}
            row["improvement"] = round(row["clarinet_sisdr"] - row["mix_sisdr"], 1)
            rows.append(row); print(json.dumps(row), flush=True)
            if i < 2:
                tag = f"{name}-{cond}"
                sf.write(f"{OUT}/{tag}-1-mix.wav", x / (np.abs(x).max() + 1e-9) * 0.9, SR)
                sf.write(f"{OUT}/{tag}-2-isolated-clarinet.wav", est / (np.abs(est).max() + 1e-9) * 0.9, SR)
                sf.write(f"{OUT}/{tag}-3-real-clarinet.wav", ref / (np.abs(ref).max() + 1e-9) * 0.9, SR)
    # Other instruments on the clean mix of piece 1, for comparison.
    d = pieces[0]; name = os.path.basename(d)
    others = {}
    for inst, f in [("saxophone", "saxphone"), ("violin", "violin"), ("bassoon", "bassoon")]:
        ref = librosa.load(f"{d}/{name}-{f}.wav", sr=SR, mono=True)[0]
        stems = [librosa.load(f"{d}/{name}-{g}.wav", sr=SR, mono=True)[0] for g in ("clarinet", "saxphone", "violin", "bassoon")]
        n = min(len(s) for s in stems); mix = sum(s[:n] for s in stems); ref = ref[:n]
        est = separate_chunked(sep, queries[inst], mix)
        others[inst] = {"mix_sisdr": round(si_sdr(mix, ref), 1), "isolated_sisdr": round(si_sdr(est, ref), 1)}
    summary = {
        "threads": THREADS, "model_load_s": round(load_s, 1), "text_encoder_s_per_prompt": round(float(np.mean(enc_s)), 3),
        "audio_s": round(audio_s, 1), "separation_s": round(sep_time, 1), "real_time_factor": round(sep_time / audio_s, 3),
        "mean_improvement_clean": round(float(np.mean([r["improvement"] for r in rows if r["cond"] == "clean"])), 1),
        "mean_improvement_phone": round(float(np.mean([r["improvement"] for r in rows if r["cond"] == "phone"])), 1),
        "other_instruments_piece1": others,
    }
    print(json.dumps(summary, indent=1))
    json.dump({"rows": rows, "summary": summary}, open(f"{OUT}/results.json", "w"), indent=1)

if __name__ == "__main__":
    main()
