package app.stillwater.e2e

/** Runs on every push and pull request (the smoke subset). The full suite runs on milestone branches and on demand. */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
annotation class Smoke

/**
 * The journey exercises a fix that lives on another branch ([issue]) until it is merged, so the smoke run excludes it
 * (`notAnnotation=app.stillwater.e2e.DependsOnFix`). The full run includes it: it must pass once the fix is integrated.
 */
@Retention(AnnotationRetention.RUNTIME)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
annotation class DependsOnFix(val issue: Int)
