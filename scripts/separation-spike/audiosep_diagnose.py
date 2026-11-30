import glob, os, numpy as np, librosa
import runpy
from transformers import RobertaTokenizer

baseline = runpy.run_path(__file__.replace("audiosep_diagnose.py", "audiosep_bach10.py"))
DL, SR = baseline["DL"], baseline["SR"]
session = baseline["session"]
separate_chunked, si_sdr = baseline["separate_chunked"], baseline["si_sdr"]
tok = RobertaTokenizer(f"{DL}/tokenizer/vocab.json", f"{DL}/tokenizer/merges.txt")
text=session("audiosep_text.onnx"); sep=session("audiosep_resunet.onnx")
def q(p):
    k=dict(tok(p, return_tensors="np", padding=True))
    return text.run(None,{"input_ids":k["input_ids"].astype(np.int64),"attention_mask":k["attention_mask"].astype(np.int64)})[0].astype(np.float32)
d=sorted(glob.glob(f"{DL}/bach/repo/[0-9][0-9]-*"))[0]; name=os.path.basename(d)
st={i:librosa.load(f"{d}/{name}-{f}.wav",sr=SR,mono=True)[0] for i,f in [("clarinet","clarinet"),("saxophone","saxphone"),("violin","violin"),("bassoon","bassoon")]}
n=min(len(v) for v in st.values()); st={k:v[:n] for k,v in st.items()}; mix=sum(st.values()); ref=st["clarinet"]
rms=lambda v: float(np.sqrt(np.mean(v**2)))
print("A) wording, clarinet in the quartet (mix SI-SDR %.1f)" % si_sdr(mix,ref))
for p in ["clarinet","a clarinet playing","solo clarinet","the sound of a clarinet","woodwind","music","speech"]:
    e=separate_chunked(sep,q(p),mix); print("  %-26s SI-SDR %5.1f  out/mix level %.2f" % (p, si_sdr(e,ref), rms(e)/rms(mix)))
print("B) clarinet + one other instrument (duet)")
for other in ["violin","bassoon","saxophone"]:
    m=ref+st[other]; e=separate_chunked(sep,q("clarinet"),m)
    print("  clarinet+%-10s mix %5.1f -> %5.1f" % (other, si_sdr(m,ref), si_sdr(e,ref)))
print("C) clarinet + non-musical sound (demo thunder/rain, looped)")
noise=librosa.load(f"{DL}/demo_input.wav",sr=SR,mono=True)[0]; noise=np.tile(noise, n//len(noise)+1)[:n]; noise=noise/rms(noise)*rms(ref)
m=ref+noise; e=separate_chunked(sep,q("clarinet"),m); print("  mix %5.1f -> %5.1f" % (si_sdr(m,ref), si_sdr(e,ref)))
