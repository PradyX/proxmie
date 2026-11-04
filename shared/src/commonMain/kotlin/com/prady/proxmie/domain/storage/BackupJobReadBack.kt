package com.prady.proxmie.domain.storage

/**
 * Compares only the fields a save actually sent. A write response is not
 * evidence; this is run against a fresh `GET` of the same job. The first
 * disagreement is described without retrying or pretending the save worked.
 */
fun backupReadBackMismatch(sent: Map<String, Any?>, after: BackupJob): String? {
    for ((field, raw) in sent) {
        when (field) {
            "id" -> if (after.id != raw) return "id is ${after.id}"
            "enabled" -> {
                val expected = raw == 1 || raw == true
                if (after.enabled != expected) return "enabled is ${after.enabled}"
            }

            "schedule" -> if (after.schedule != raw) return "schedule is ${after.schedule}"
            "node" -> if ((after.node ?: "") != raw) {
                return "node is ${after.node ?: "all nodes"}"
            }

            "storage" -> if (after.storage != raw) return "storage is ${after.storage}"
            "all" -> {
                val expectedAll = raw == 1
                if (expectedAll && after.selection != JobSelection.all) {
                    return "guest selection is ${after.selection.name}"
                }
            }

            "vmid" -> {
                val expected = parseGuestIdsText(raw.toString()).ids
                if (!same(expected, after.vmids)) {
                    return "selected guests are ${after.vmids.joinToString(", ")}"
                }
            }

            "exclude" -> {
                val expected = parseGuestIdsText(raw.toString()).ids
                if (!same(expected, after.excludes)) {
                    return "excluded guests are ${after.excludes.joinToString(", ")}"
                }
            }

            "mode" -> if (after.mode != raw) return "mode is ${after.mode ?: "unset"}"
            "compress" -> if (after.compression != raw) {
                return "compression is ${after.compression ?: "unset"}"
            }

            "notification-mode" -> if (after.notificationMode != raw) {
                return "notification mode is ${after.notificationMode ?: "unset"}"
            }

            "repeat-missed" -> {
                val expected = raw == 1 || raw == true
                if (after.repeatMissed != expected) {
                    return "repeat-missed is ${after.repeatMissed ?: "unset"}"
                }
            }

            "prune-backups" -> {
                val expected = parsePrune(raw.toString())
                if (expected == null || expected != after.retention) {
                    return "retention is ${after.retention.label}"
                }
            }

            "comment" -> if ((after.comment ?: "") != raw) {
                return "comment is ${after.comment ?: "unset"}"
            }

            "delete" -> {
                for (deleted in raw.toString().split(',')) {
                    when (deleted.trim()) {
                        "vmid" -> if (after.vmids.isNotEmpty()) {
                            return "selected guests are still ${after.vmids.joinToString(", ")}"
                        }

                        "exclude" -> if (after.excludes.isNotEmpty()) {
                            return "exclusions are still ${after.excludes.joinToString(", ")}"
                        }

                        "node" -> if (after.node != null) return "node is still ${after.node}"
                        "comment" -> if (after.comment != null) return "comment is still set"
                        "notification-mode" -> if (after.notificationMode != null) {
                            return "notification mode is still ${after.notificationMode}"
                        }

                        "repeat-missed" -> if (after.repeatMissed != null) {
                            return "repeat-missed is still set"
                        }

                        "prune-backups" -> if (after.retention.set) {
                            return "retention is still ${after.retention.label}"
                        }

                        else -> return "$deleted could not be confirmed"
                    }
                }
            }

            else -> return "$field could not be confirmed"
        }
    }
    return null
}

private fun same(left: List<Int>, right: List<Int>): Boolean =
    left.sorted() == right.sorted()

private fun parsePrune(value: String): JobRetention? {
    if (value == "keep-all=1") return JobRetention(keepAll = true)
    var last: Int? = null
    var daily: Int? = null
    var weekly: Int? = null
    var monthly: Int? = null
    var yearly: Int? = null
    for (part in value.split(',')) {
        val pieces = part.trim().split('=')
        if (pieces.size != 2) return null
        val number = pieces[1].toIntOrNull()?.takeIf { it in 0..10_000 } ?: return null
        when (pieces[0]) {
            "keep-last" -> last = number
            "keep-daily" -> daily = number
            "keep-weekly" -> weekly = number
            "keep-monthly" -> monthly = number
            "keep-yearly" -> yearly = number
            else -> return null
        }
    }
    return JobRetention(last, daily, weekly, monthly, yearly)
}
