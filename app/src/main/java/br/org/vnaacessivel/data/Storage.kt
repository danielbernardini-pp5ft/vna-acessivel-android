package br.org.vnaacessivel.data

import br.org.vnaacessivel.domain.Complex
import br.org.vnaacessivel.domain.DeviceInfo
import br.org.vnaacessivel.domain.Marker
import br.org.vnaacessivel.domain.Measurement
import br.org.vnaacessivel.domain.SCHEMA_VERSION
import br.org.vnaacessivel.domain.SweepConfig
import br.org.vnaacessivel.domain.SweepPoint
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.Instant

class StorageError(message: String) : Exception(message)

fun measurementToJson(measurement: Measurement): String {
    val root = JSONObject()
    root.put("schema_version", SCHEMA_VERSION)
    root.put("timestamp", measurement.timestamp)
    root.put(
        "device",
        JSONObject()
            .put("model", measurement.device.model)
            .put("firmware", measurement.device.firmware)
            .put("serial", measurement.device.serial)
            .put("info_text", measurement.device.infoText)
            .put("identified", measurement.device.identified)
    )
    root.put("z0", measurement.z0)
    root.put("notes", measurement.notes)
    root.put(
        "config",
        JSONObject()
            .put("start_hz", measurement.config.startHz)
            .put("stop_hz", measurement.config.stopHz)
            .put("points", measurement.config.points)
    )
    val points = JSONArray()
    for (point in measurement.points) {
        val item = JSONObject()
        item.put("frequency_hz", point.frequencyHz)
        item.put("s11", JSONArray().put(point.s11.re).put(point.s11.im))
        if (point.s21 != null) {
            item.put("s21", JSONArray().put(point.s21.re).put(point.s21.im))
        } else {
            item.put("s21", JSONObject.NULL)
        }
        points.put(item)
    }
    root.put("points", points)
    val markers = JSONArray()
    for (marker in measurement.markers) {
        markers.put(
            JSONObject()
                .put("id", marker.id)
                .put("name", marker.name)
                .put("frequency_hz", marker.frequencyHz)
                .put("estimated", marker.estimated)
                .put("note", marker.note)
        )
    }
    root.put("markers", markers)
    return root.toString(2)
}

fun measurementFromJson(text: String): Measurement {
    val root = try {
        JSONObject(text)
    } catch (exc: JSONException) {
        throw StorageError("Arquivo JSON inválido: ${exc.message}")
    }
    val version = if (root.has("schema_version")) {
        val value = root.get("schema_version")
        if (value !is Int && value !is Long) {
            throw StorageError("Arquivo de medição inválido.")
        }
        (value as Number).toInt()
    } else {
        0
    }
    if (version > SCHEMA_VERSION) {
        throw StorageError(
            "O arquivo foi criado por uma versão mais nova do aplicativo."
        )
    }
    try {
        val configData = root.getJSONObject("config")
        val config = SweepConfig(
            startHz = configData.getLong("start_hz"),
            stopHz = configData.getLong("stop_hz"),
            points = configData.getInt("points"),
        )
        val pointArray = root.getJSONArray("points")
        val points = mutableListOf<SweepPoint>()
        for (index in 0 until pointArray.length()) {
            val item = pointArray.getJSONObject(index)
            val s11Data = item.getJSONArray("s11")
            val s11 = Complex(s11Data.getDouble(0), s11Data.getDouble(1))
            var s21: Complex? = null
            if (item.has("s21") && !item.isNull("s21")) {
                val s21Data = item.getJSONArray("s21")
                s21 = Complex(s21Data.getDouble(0), s21Data.getDouble(1))
            }
            points.add(
                SweepPoint(
                    frequencyHz = item.getLong("frequency_hz"),
                    s11 = s11,
                    s21 = s21,
                )
            )
        }
        val deviceData = root.optJSONObject("device") ?: JSONObject()
        val device = DeviceInfo(
            model = deviceData.optString("model", "desconhecido"),
            firmware = deviceData.optString("firmware", "desconhecido"),
            serial = deviceData.optString("serial", ""),
            infoText = deviceData.optString("info_text", ""),
            identified = deviceData.optBoolean("identified", false),
        )
        val markers = mutableListOf<Marker>()
        val markerArray = root.optJSONArray("markers") ?: JSONArray()
        for (index in 0 until markerArray.length()) {
            val item = markerArray.getJSONObject(index)
            markers.add(
                Marker(
                    id = item.getInt("id"),
                    name = item.getString("name"),
                    frequencyHz = item.getLong("frequency_hz"),
                    estimated = item.optBoolean("estimated", false),
                    note = item.optString("note", ""),
                )
            )
        }
        val z0 = if (root.has("z0")) root.getDouble("z0") else 50.0
        if (!z0.isFinite() || z0 <= 0) {
            throw IllegalArgumentException("Z0 deve ser um número positivo.")
        }
        val measurement = Measurement(
            config = config,
            points = points,
            timestamp = root.optString("timestamp", Instant.now().toString()),
            device = device,
            z0 = z0,
            notes = root.optString("notes", ""),
            markers = markers,
            schemaVersion = if (version == 0) SCHEMA_VERSION else version,
        )
        if (measurement.points.isEmpty()) {
            throw StorageError("A medição não contém pontos.")
        }
        if (measurement.points.size != measurement.config.points) {
            throw StorageError(
                "A quantidade de pontos do arquivo não corresponde à configuração."
            )
        }
        return measurement
    } catch (exc: StorageError) {
        throw exc
    } catch (exc: Exception) {
        if (exc is IllegalArgumentException && exc.message?.contains("Z0") == true) {
            throw StorageError("Arquivo de medição inválido: ${exc.message}")
        }
        throw StorageError("Arquivo de medição inválido: ${exc.message}")
    }
}
