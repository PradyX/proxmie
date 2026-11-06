package com.prady.proxmie.domain.widgets

/** iOS has no AppWidget surface in this port. */
actual fun platformHomeWidgetPublisher(): HomeWidgetPublisher = NoopHomeWidgetPublisher
