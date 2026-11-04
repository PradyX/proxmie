package com.prady.proxmie.domain.storage

import com.prady.proxmie.domain.monitoring.StorageContent
import com.prady.proxmie.domain.monitoring.StorageVolume
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StorageOverviewTest {
    private fun mount(node: String, storage: String) = StorageMount(
        target = StorageTarget("server", node, storage),
        status = StorageStatus.available,
    )

    private fun volume(
        id: String,
        content: String? = "backup",
        createdAt: Long? = null,
        size: Long? = 100,
    ) = StorageVolume(
        volumeId = "local:$id",
        node = "pve",
        storage = "local",
        size = size,
        content = content,
        createdAt = createdAt,
    )

    @Test
    fun mountsAreGroupedPerNodeAndSorted() {
        val groups = listOf(
            mount("pve2", "tank"),
            mount("pve", "local-zfs"),
            mount("pve", "local"),
        ).groupedByNode()

        assertEquals(listOf("pve", "pve2"), groups.map { it.node })
        assertEquals(listOf("local", "local-zfs"), groups.first().mounts.map { it.target.storage })
    }

    @Test
    fun backupVolumesExcludeOtherContentAndSortNewestFirst() {
        val content = StorageContent(
            node = "pve",
            storage = "local",
            volumes = listOf(
                volume("backup/old.vma.zst", createdAt = 100, size = 10),
                volume("backup/new.vma.zst", createdAt = 300, size = 20),
                volume("iso/debian.iso", content = "iso"),
                volume("backup/unknown.vma.zst", content = null, createdAt = 200, size = 30),
                volume("snippets/cloud.yaml", content = null),
            ),
        )

        assertEquals(
            listOf("backup/new.vma.zst", "backup/unknown.vma.zst", "backup/old.vma.zst"),
            content.backupVolumes().map { it.displayName },
        )
        assertEquals(60L, content.backupBytes())
    }

    @Test
    fun aMissingBackupSizeMakesTheTotalUnavailable() {
        val content = StorageContent(
            node = "pve",
            storage = "local",
            volumes = listOf(
                volume("backup/known.vma.zst", size = 10),
                volume("backup/unknown.vma.zst", size = null),
            ),
        )
        assertNull(content.backupBytes())
    }

    @Test
    fun anEmptyBackupListIsZeroBytesNotUnknown() {
        val content = StorageContent(node = "pve", storage = "local", volumes = emptyList())
        assertEquals(0L, content.backupBytes())
    }
}
