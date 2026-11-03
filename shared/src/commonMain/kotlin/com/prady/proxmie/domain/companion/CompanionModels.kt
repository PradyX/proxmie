package com.prady.proxmie.domain.companion

/** 1:1 with Flutter's `ServerProfile`: the shareable shape of a connection. */
data class ServerProfile(
    val id: String,
    val name: String,
    val primary: ServerAddress,
    val kind: AddressKind,
    val localBackup: ServerAddress? = null,
)

enum class GuestKind {
    vm,
    container,
}

val GuestKind.label: String
    get() = if (this == GuestKind.vm) "Virtual machine" else "LXC container"

val GuestKind.shortLabel: String
    get() = if (this == GuestKind.vm) "VM" else "LXC"

val GuestKind.pluralLabel: String
    get() = if (this == GuestKind.vm) "VMs" else "LXCs"
