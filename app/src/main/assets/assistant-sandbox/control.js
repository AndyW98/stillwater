"use strict";

let worker;
let timer;
window.stillwaterResult = null;

function complete(result) {
    clearTimeout(timer);
    worker?.terminate();
    worker = undefined;
    window.stillwaterResult = result;
}

window.stillwaterRun = function (input) {
    worker?.terminate();
    window.stillwaterResult = null;
    worker = new Worker("worker.mjs", { type: "module" });
    worker.onmessage = ({ data }) => {
        const output = typeof data?.output === "string" ? data.output.slice(0, 16384) : "";
        if (typeof data?.error === "string") {
            complete({ output, error: data.error.slice(0, 16384) });
            return;
        }
        const files = data?.files;
        if (files === null || typeof files !== "object" || Array.isArray(files)) {
            complete({ error: "The runner returned an invalid workspace." });
            return;
        }
        const names = Object.keys(files);
        if (names.length > 16 || !names.every(name => /^[A-Za-z0-9][A-Za-z0-9._-]{0,63}$/.test(name) &&
            typeof files[name] === "string" && files[name].length <= 16384)) {
            complete({ error: "The runner returned an invalid workspace." });
            return;
        }
        complete({ output, files });
    };
    worker.onerror = () => complete({ error: "Couldn't start the Python runtime." });
    timer = setTimeout(() => complete({ error: "Python execution timed out." }), 18000);
    worker.postMessage(input);
};
