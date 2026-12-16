package app.stillwater.e2e

/** Runs on every push and pull request (the smoke subset). The full suite runs on milestone branches and on demand. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
annotation class Smoke
