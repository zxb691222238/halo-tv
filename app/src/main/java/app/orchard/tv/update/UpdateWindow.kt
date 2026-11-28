package app.orchard.tv.update

/** Persisted check times can be ahead of the TV clock after boot or a network time correction. */
internal fun withinUpdateWindow(now: Long, previous: Long, duration: Long): Boolean =
    previous > 0L && previous <= now && now - previous < duration
