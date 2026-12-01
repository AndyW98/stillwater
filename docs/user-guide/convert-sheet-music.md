# Convert sheet music to MusicXML

Stillwater can turn a printed part into a **MusicXML draft**. You can open the draft in MuseScore or another
notation app to play it back, transpose it or edit it. Conversion uses your own AI connection, so it needs
an AI model that can see images (see [Connect a provider](ai-assistant.md#connect-a-provider)).

!!! warning "It's a draft"
    AI models misread notes, rhythms and accidentals. Check the draft against the page before you rely on
    it, especially for a performance.

## Convert a score

1. Turn on the AI assistant and add a connection that can see images: OpenRouter, Gemini, ChatGPT or Claude.
2. Open the PDF in Stillwater and choose **⋮ → Convert to MusicXML…**.
3. Choose **This page** or **All pages**, then **Convert**. The button fills as each line of music is
   read. **Cancel** stops it, and nothing is saved.
4. When it finishes, **"‹title› (MusicXML)"** appears in the same folder as the score, linked to it. The
   dialog lists anything that looked wrong, such as a measure whose notes don't add up to the time
   signature.

How it works: Stillwater finds each line of music on the page and sends that line as a picture to your AI
connection. It asks for the notes in ABC notation, then builds and checks the MusicXML on your phone.
The key, time signature and note length carry over from line to line.

## What works best

- **Clear printed parts for one instrument**, such as a clarinet, flute or saxophone part. Piano and other
  multi-staff scores, chords, lyrics and grace notes aren't supported yet.
- **A strong vision model.** In published tests the largest models read music much better than small or
  "flash" ones.
- **Level, clean pages.** PDFs work now. Photos and the camera come next; they need straightening first.

Requests are billed by your AI provider. A page usually takes one request per line of music. Keep the reader
open while it runs.
