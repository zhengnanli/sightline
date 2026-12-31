package sightline

/** Starts a camera made of software on a free port: tools/fake_zf.py, or another one. */
class Fake(vararg options: String, port: Int = 0, model: String = "zf") : AutoCloseable {
    private val process = ProcessBuilder("python3", System.getProperty("root") + "/tools/fake_$model.py", "--port", "$port", *options)
        .redirectError(ProcessBuilder.Redirect.INHERIT).start()
    val port = process.inputStream.bufferedReader().readLine().removePrefix("port ").toInt()

    override fun close() {
        process.destroyForcibly().waitFor()
    }
}
