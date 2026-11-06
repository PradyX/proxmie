package com.prady.proxmie.domain.widgets

/** iOS has no AppWidget surface in this port. */
actual fun platformLabWidgetPublisher(): LabWidgetPublisher = NoopLabWidgetPublisher
