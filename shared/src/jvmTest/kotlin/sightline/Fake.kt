package sightline

/** Starts tools/fake_zf.py on a free port. */
class Fake(vararg options: String, port: Int = 0) : AutoCloseable {
    private val process = ProcessBuilder("python3", System.getProperty("root") + "/tools/fake_zf.py", "--port", "$port", *options)
        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val port = process.inputStream.bufferedReader().readLine().removePrefix("port ").toInt()

    override fun close() {
        process.destroyForcibly().waitFor()
    }
}
