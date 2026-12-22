package com.pixmickey.phone.network

import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class PhoneHandshakeTest {
    private val store = object : PairingStore {
        override val phoneId = "phone"
        override fun secret(macId: String): ByteArray? = null
        override fun save(macId: String, secret: ByteArray) = error("must not save")
        override fun clear() {}
    }

    @Test fun commandBeforePairingIsRejected() {
        assertThrows(Exception::class.java) {
            PhoneHandshake(store).receive("""{"type":"start","id":"x","mode":"hybrid"}""")
        }
    }

    @Test fun nothingToApproveWithoutAPairingRequest() {
        assertNull(PhoneHandshake(store).approve("0000"))
    }
}
