import { loadPyodide } from "./runtime/pyodide.mjs";

const LIMIT = 16 * 1024;
const MAX_FILES = 16;
const WORKSPACE = "/workspace";
const safeName = /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/;

self.onmessage = async ({ data }) => {
    let output = "";
    const append = (text) => { output = (output + text + "\n").slice(0, LIMIT); };
    try {
        const runtime = new URL("./runtime/", self.location.href).href;
        const python = await loadPyodide({
            indexURL: runtime,
            lockFileURL: new URL("pyodide-lock.json", runtime).href,
            stdout: append,
            stderr: append,
        });
        const fs = python.FS;
        fs.mkdir(WORKSPACE);
        fs.chdir(WORKSPACE);
        for (const [name, text] of Object.entries(data.files)) {
            if (safeName.test(name)) fs.writeFile(name, text);
        }

        try {
            python.runPython(data.code);
        } catch (error) {
            self.postMessage({ error: String(error).slice(0, LIMIT), output });
            return;
        }

        const files = Object.create(null);
        const names = fs.readdir(WORKSPACE).filter(name => name !== "." && name !== "..");
        if (names.length > MAX_FILES) throw new Error("The workspace can hold up to 16 files.");
        let total = 0;
        for (const name of names) {
            if (!safeName.test(name)) throw new Error("Use simple names for workspace files.");
            const path = WORKSPACE + "/" + name;
            const stat = fs.lstat(path);
            if (!fs.isFile(stat.mode) || stat.size > LIMIT) throw new Error("Workspace outputs must be small text files.");
            total += stat.size;
            if (total > 64 * 1024) throw new Error("The workspace is full.");
            files[name] = new TextDecoder("utf-8", { fatal: true }).decode(fs.readFile(path));
        }
        self.postMessage({ output, files });
    } catch (error) {
        self.postMessage({ error: String(error).slice(0, LIMIT), output });
    }
};
