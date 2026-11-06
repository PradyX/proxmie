package com.prady.proxmie.domain.widgets

/** The desktop shell has no home-screen widget host. */
actual fun platformHomeWidgetPublisher(): HomeWidgetPublisher = NoopHomeWidgetPublisher
