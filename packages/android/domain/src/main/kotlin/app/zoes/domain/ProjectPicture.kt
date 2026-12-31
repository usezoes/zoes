package app.zoes.domain

/** Which of `count` pictures a project named `name` goes by: the same on every launch and device, and as the desktop and iOS pick it. */
fun projectPicture(name: String, count: Int): Int =
    (name.codePoints().toArray().fold(5381u) { hash, c -> hash * 33u + c.toUInt() } % count.toUInt()).toInt()
