package cl.homeguard.app.central

import android.content.Context
import android.hardware.Sensor as HwSensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Sensores reales del teléfono central, para que la demo no dependa solo de botones:
 * - sensor de proximidad = sensor IR de obstáculos (tapar el sensor = obstáculo);
 * - acelerómetro = sensor de movimiento PIR (mover el teléfono = movimiento).
 */
class PhoneSensors(context: Context, private val onChange: (Sensor, Boolean) -> Unit) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val proximity = sm.getDefaultSensor(HwSensor.TYPE_PROXIMITY)
    private val accel = sm.getDefaultSensor(HwSensor.TYPE_ACCELEROMETER)
    private var lastNear = false
    private var lastMagnitude = -1f
    private var pirUntil = 0L
    private var pirActive = false

    val hasProximity get() = proximity != null
    val hasAccelerometer get() = accel != null

    fun start() {
        proximity?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
        accel?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        sm.unregisterListener(this)
        if (lastNear) { lastNear = false; onChange(Sensor.IR, false) }
        if (pirActive) { pirActive = false; onChange(Sensor.PIR, false) }
        lastMagnitude = -1f
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            HwSensor.TYPE_PROXIMITY -> {
                val near = e.values[0] < (proximity?.maximumRange ?: 5f).coerceAtMost(3f)
                if (near != lastNear) { lastNear = near; onChange(Sensor.IR, near) }
            }
            HwSensor.TYPE_ACCELEROMETER -> {
                val (x, y, z) = Triple(e.values[0], e.values[1], e.values[2])
                val m = sqrt(x * x + y * y + z * z)
                val now = System.currentTimeMillis()
                if (lastMagnitude >= 0 && abs(m - lastMagnitude) > 1.5f) {
                    pirUntil = now + 2_000
                    if (!pirActive) { pirActive = true; onChange(Sensor.PIR, true) }
                } else if (pirActive && now > pirUntil) {
                    pirActive = false; onChange(Sensor.PIR, false)
                }
                lastMagnitude = m
            }
        }
    }

    override fun onAccuracyChanged(sensor: HwSensor?, accuracy: Int) {}
}
