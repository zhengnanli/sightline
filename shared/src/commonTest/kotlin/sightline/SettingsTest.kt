package sightline

import kotlin.test.Test
import kotlin.test.assertEquals
import sightline.camera.Setting
import sightline.nikon.props
import sightline.ptp.Value

class SettingsTest {
    /** The numbers are the lists of a Z f with firmware 3.01. A value without a name would be missing in the app. */
    @Test
    fun allValuesOfTheZfHaveNames() {
        val values = mapOf(
            Setting.Mode to listOf(1, 2, 3, 4, 0x8010),
            Setting.WhiteBalance to listOf(2, 4, 5, 6, 7, 0x8010, 0x8011, 0x8012, 0x8013, 0x8015, 0x8016),
            Setting.FileType to listOf(0, 1, 2, 3, 4, 5, 7, 8, 9, 10, 11, 12, 13, 0x000801, 0x010800, 0x010A00),
            Setting.ImageArea to listOf(0, 2, 4, 5),
            Setting.FocusMode to listOf(0, 1, 2, 4),
            Setting.FocusArea to listOf(2, 0x8010, 0x8011, 0x8012, 0x8013, 0x8014, 0x8018, 0x8019, 0x801E, 0x801F, 0x8033),
            Setting.Subject to (0..6).toList(),
            Setting.Metering to listOf(2, 3, 4, 0x8010),
            Setting.Stabilizer to listOf(0, 1, 2, 0x64),
            Setting.Release to listOf(1, 2, 0x8010, 0x8011, 0x8019, 0x810F, 0x811E),
            Setting.ShutterType to listOf(0, 1, 2),
            Setting.Microphone to listOf(0, 1, 2),
            Setting.PictureControl to (1..11) + (101..120) + (201..209) + 100,
        )
        for ((setting, numbers) in values) {
            val names = numbers.map { props.getValue(setting).label(Value.Number(it.toLong())) }
            assertEquals(numbers.size, names.filterNotNull().toSet().size, "$setting: $names")
        }
    }
}
