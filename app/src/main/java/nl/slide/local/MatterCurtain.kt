package nl.slide.local

import kotlin.math.roundToInt
import org.json.JSONObject

/** Window Covering lift values express closure in hundredths of one percent. */
internal class MatterCurtain(private val motor: Motor) {
    fun currentLift(): Int {
        val raw = SlideApi.info(motor).second
        val open = motor.convert(raw)
        return ((1.0 - open) * 10000).roundToInt()
    }

    fun moveToLift(lift: Int) {
        require(lift in 0..10000)
        SlideApi.info(motor)
        val open = 1.0 - lift / 10000.0
        SlideApi.request(motor, "SetPos", JSONObject().put("pos", motor.convert(open)))
    }

    fun stop() {
        SlideApi.info(motor)
        SlideApi.request(motor, "Stop")
    }
}
