package com.osfans.trime.ime.tv.remote

import com.osfans.trime.ime.tv.session.EditorEpoch
import io.kotest.core.spec.style.StringSpec
import io.kotest.matchers.shouldBe

class PairingManagerTest : StringSpec({
    "pair token is one use and client token is independent" {
        var now = 0L
        val manager = PairingManager(now = { now })
        val epoch = EditorEpoch("a", 1)
        val pair = manager.open(epoch)
        pair.length shouldBe 32
        val client = manager.pair(pair)!!
        (client.token != pair) shouldBe true
        manager.pair(pair) shouldBe null
        manager.authorize(pair) shouldBe null
        manager.authorize(client.token) shouldBe epoch
        manager.close()
        manager.authorize(client.token) shouldBe null
    }
    "pair expiry and polling does not refresh idle timeout" {
        var now = 0L
        val manager = PairingManager(now = { now })
        val pair = manager.open(EditorEpoch("a", 1))
        now = 120_000
        manager.pair(pair) shouldBe null
        val newPair = manager.open(EditorEpoch("b", 2))
        val client = manager.pair(newPair)!!
        now += 599_999
        manager.authorize(client.token) shouldBe client.epoch
        now++
        manager.authorize(client.token) shouldBe null
    }
    "re-pair revokes old client and valid user commands refresh idle" {
        var now = 0L
        val manager = PairingManager(now = { now })
        val old = manager.pair(manager.open(EditorEpoch("a", 1)))!!
        now = 590_000
        manager.touch(old.token) shouldBe true
        now = 600_000
        manager.authorize(old.token) shouldBe old.epoch
        val fresh = manager.open(EditorEpoch("b", 2))
        manager.authorize(old.token) shouldBe null
        manager.pair(fresh)!!.epoch shouldBe EditorEpoch("b", 2)
    }
    "write requests are limited to ten per second" {
        var now = 0L
        val manager = PairingManager(now = { now })
        val client = manager.pair(manager.open(EditorEpoch("a", 1)))!!
        repeat(10) { manager.allowWrite(client.token) shouldBe true }
        manager.allowWrite(client.token) shouldBe false
        now = 1000
        manager.allowWrite(client.token) shouldBe true
    }
})
