package app.stillwater.storage

import java.io.IOException

/** Not enough free storage for a job (isolating a part, transcribing); the message says how much is needed. */
class InsufficientSpaceException(message: String) : IOException(message)
