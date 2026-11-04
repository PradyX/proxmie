package com.prady.proxmie.presentation.navigation

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals

/** One-shot navigation: buffered until collected, never replayed afterwards. */
@OptIn(ExperimentalCoroutinesApi::class)
class NavigationEventsTest {

    @Test
    fun anEventSentBeforeCollectionIsDeliveredOnce() = runTest {
        val navigation = NavigationEvents()
        navigation.send(NavigationEvent.Session(hasSession = true))

        val first = navigation.events.first()
        assertEquals(NavigationEvent.Session(hasSession = true), first)
    }

    @Test
    fun aCollectedEventIsNotReplayedToTheNextCollector() = runTest {
        val navigation = NavigationEvents()
        navigation.send(NavigationEvent.OpenHome)

        val collected = navigation.events.first()
        assertEquals(NavigationEvent.OpenHome, collected)

        // A second collection must not repeat a navigation that already happened:
        // it should simply wait for the next intent. Sending one proves the flow
        // is live rather than closed by the first receiver.
        navigation.send(NavigationEvent.OpenNotifications)
        assertEquals(NavigationEvent.OpenNotifications, navigation.events.first())
    }

    @Test
    fun eventsArriveInOrder() = runTest {
        val navigation = NavigationEvents()
        navigation.send(NavigationEvent.OpenGuest("pve:lxc:100"))
        navigation.send(NavigationEvent.ResetToConnections)

        val seen = withTimeout(5_000) { navigation.events.take(2).toList() }
        assertEquals(
            listOf(
                NavigationEvent.OpenGuest("pve:lxc:100"),
                NavigationEvent.ResetToConnections,
            ),
            seen,
        )
    }
}
