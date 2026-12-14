package info.cemu.cemu.extras

object PadProtocol {
    const val PORT = 26900
    const val MAGIC = 0x43504431
    const val WIDTH = 848
    const val HEIGHT = 480

    const val TOUCH = 1
    const val BUTTON = 2
    const val AXIS = 3
    const val MOTION = 4
    const val MOTION_STOP = 5
    const val PING = 6

    const val TOUCH_DOWN = 0
    const val TOUCH_MOVE = 1
    const val TOUCH_UP = 2
}
