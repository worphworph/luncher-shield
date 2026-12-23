package com.luncher.launcher.settings
import org.junit.Assert.*
import org.junit.Test
class DeviceInventoryTest {
    @Test fun parserKeepsUnknownMetadataAndApkPathEquals() {
        val rows=DeviceInventory.parse("package:/data/app/~~aa==/base.apk=com.example uid:10123\npackage:/mnt/expand/abcd/base.apk=com.other uid:10124","package:com.other","package:com.example")
        assertEquals(2,rows.size)
        assertEquals("com.example",rows[0].name)
        assertEquals(10123,rows[0].uid)
        assertEquals(false,rows[0].enabled)
        assertEquals("internal",rows[0].volume)
        assertEquals(true,rows[1].system)
        assertEquals("abcd",rows[1].volume)
        assertNull(DeviceInventory.parse("package:com.unknown",null,null).single().enabled)
    }
    @Test fun distinguishesAdoptedPrivateApkFromPortableAndInternal() {
        val uuid="0a7e6449-9e19-499e-8e8f-0948d5f03850"
        val path="/mnt/expand/$uuid/app/com.example/base.apk"
        assertEquals(uuid,DeviceInventory.volumeForApk(path))
        assertEquals(uuid,DeviceInventory.parse("package:$path=com.example uid:10123",null,null).single().volume)
        assertEquals("internal",DeviceInventory.volumeForApk("/data/app/com.example/base.apk"))
        assertNull(DeviceInventory.volumeForApk("/storage/38E5-C1B4/file.apk"))
    }
}
