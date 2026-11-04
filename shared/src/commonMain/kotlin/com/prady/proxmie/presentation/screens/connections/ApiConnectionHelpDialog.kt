package com.prady.proxmie.presentation.screens.connections

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.prady.proxmie.domain.connections.AuthenticationMethod

/**
 * Setup guidance only: opening this dialog never changes server permissions.
 * Copy is 1:1 with Flutter's `ApiConnectionHelpDialog`.
 */
@Composable
fun ApiConnectionHelpDialog(
    method: AuthenticationMethod,
    onDismiss: () -> Unit,
) {
    val password = method == AuthenticationMethod.password
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = com.prady.proxmie.presentation.theme.PanelShape,
        title = {
            Text(if (password) "Password connection help" else "API connection help")
        },
        text = {
            Column(
                Modifier
                    .widthIn(max = 560.dp)
                    .heightIn(max = 560.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    if (password) {
                        "Create a dedicated user with read-only access, then sign in with " +
                            "that user’s password."
                    } else {
                        "Use an account that can manage users and permissions in Proxmox. " +
                            "Follow these five steps for read-only access across your Datacenter."
                    },
                )
                Spacer(Modifier.height(24.dp))
                HelpStep(
                    number = "1",
                    title = "Create a dedicated user",
                    path = "Datacenter / Permissions / Users / Add",
                ) {
                    SettingsBlock(
                        "User name: example\nRealm: Proxmox VE authentication server (pve)\n" +
                            "Password: set and confirm in Proxmox\nEnabled: checked",
                    )
                    Text(
                        if (password) {
                            "This creates example@pve. Enter example as the username, select " +
                                "Proxmox VE as the realm, and enter its password in Proxmie. For " +
                                "@pam, the Linux user must already exist on the host and have a " +
                                "password; adding a Proxmox user alone does not create a Linux account."
                        } else {
                            "This creates example@pve. Proxmie uses the token secret, so keep " +
                                "this password in Proxmox. If you already have a dedicated user, " +
                                "use its exact name and realm instead. For example@pam, replace " +
                                "@pve with @pam throughout this guide."
                        },
                    )
                }
                HelpStep(
                    number = "2",
                    title = "Give the user read-only access",
                    path = "Datacenter / Permissions / Add / User Permission",
                ) {
                    SettingsBlock(
                        "Path: /\nUser: example@pve\nRole: PVEAuditor\nPropagate: checked",
                    )
                    Text(
                        "Choose PVEAuditor from the Role dropdown here. It is a built-in " +
                            "read-only role; you do not need to create a custom role in Roles.",
                    )
                }
                if (password) {
                    HelpStep(
                        number = "3",
                        title = "Sign in on the same setup screen",
                    ) {
                        SettingsBlock(
                            "Authentication: Username & password\nUsername: example\n" +
                                "Realm: Proxmox VE (pve)\nPassword: the password for this user",
                        )
                        Text(
                            "Use the correct realm. Proxmie securely saves the password on this " +
                                "device. If this account requires 2FA, a prompt offers only its " +
                                "available authenticator codes, recovery keys or Yubico OTP. " +
                                "Codes are never saved. WebAuthn/U2F security-key login is not " +
                                "supported yet; use an API token for those accounts. Keep 2FA " +
                                "enabled in Proxmox.",
                        )
                    }
                } else {
                    HelpStep(
                        number = "3",
                        title = "Create the API token",
                        path = "Datacenter / Permissions / API Tokens / Add",
                    ) {
                        SettingsBlock(
                            "User: example@pve\nToken ID: token-name\n" +
                                "Privilege Separation: checked",
                        )
                        Text(
                            "Token ID in this Proxmox form is just the short name: token-name. " +
                                "Choose an expiry date that suits you, then add the token. Copy " +
                                "its secret when it appears; Proxmox shows it only once.",
                        )
                    }
                    HelpStep(
                        number = "4",
                        title = "Give the token read-only access too",
                        path = "Datacenter / Permissions / Add / API Token Permission",
                    ) {
                        SettingsBlock(
                            "Path: /\nAPI Token: example@pve!token-name\nRole: PVEAuditor\n" +
                                "Propagate: checked",
                        )
                        Text(
                            "Keep Privilege Separation enabled. The token can use only " +
                                "permissions granted to both the user and the token, so both " +
                                "permission entries are needed.",
                        )
                        Spacer(Modifier.height(10.dp))
                        Text(
                            "The Permissions window under Users displays existing grants. Add " +
                                "them from the main Datacenter / Permissions page using Add.",
                        )
                    }
                    HelpStep(
                        number = "5",
                        title = "Enter the token in Proxmie",
                    ) {
                        SettingsBlock(
                            "API token ID: example@pve!token-name\nToken secret: the secret " +
                                "shown when you created the token",
                        )
                        Text(
                            "Use your actual user, realm and token name. For the same example " +
                                "in the PAM realm, the full ID is example@pam!token-name. Paste " +
                                "the secret into the Token secret field, then continue to " +
                                "Connect and save.",
                        )
                    }
                }
                Text(
                    if (password) {
                        "Missing resources? Check the user’s PVEAuditor permission at Path / " +
                            "with Propagate. Sign-in rejected? Check the username, realm, " +
                            "password, enabled user and expiry."
                    } else {
                        "Permission denied or missing resources? Check both permission " +
                            "entries, Path / and Propagate. Token rejected? Check the full ID, " +
                            "secret, enabled user and expiry date."
                    },
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    "Storage and backups: PVEAuditor supports capacity and recent server-wide " +
                        "backup activity. Proxmox may hide individual backup files behind " +
                        "privileges beyond audit access. Keep the read-only role; Proxmie does " +
                        "not need storage-write permissions to show recent activity.",
                )
                Spacer(Modifier.height(16.dp))
                Text("Optional power actions", fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "For Start and Graceful shutdown on one VM or LXC, create or edit a role " +
                        "such as ProxmiePower with VM.Audit and VM.PowerMgmt under Datacenter / " +
                        "Permissions / Roles. Assign that role at /vms/ID to " +
                        (if (password) {
                            "the signed-in user"
                        } else {
                            "both the dedicated user and the exact separated API token used by Proxmie"
                        }) +
                        ", replacing ID with the VM or LXC’s ID. A role at this VM/LXC path can " +
                        "replace inherited roles, so VM.Audit must be included to keep the VM or " +
                        "LXC visible. Keep the existing PVEAuditor grants at /" +
                        (if (password) "" else " and privilege separation") +
                        ". Then choose Recheck permissions on the VM or LXC. Power access also " +
                        "permits other power changes through Proxmox; enable it only when " +
                        "wanted. HA-managed VMs and LXCs use Proxmox’s HA controls.",
                )
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Got it") }
        },
    )
}

@Composable
private fun HelpStep(
    number: String,
    title: String,
    path: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        Text("$number. $title", style = MaterialTheme.typography.titleMedium)
        if (path != null) {
            Spacer(Modifier.height(8.dp))
            SelectionContainer {
                Text(
                    path,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        content()
    }
}

@Composable
private fun SettingsBlock(text: String) {
    SelectionContainer {
        Text(
            text,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp)
                .background(
                    MaterialTheme.colorScheme.surfaceContainerLow,
                    RoundedCornerShape(12.dp),
                )
                .padding(14.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
