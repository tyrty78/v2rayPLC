package com.v2ray.ang.core

import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.V2rayConfig
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CoreConfigManagerNaiveUdpTest {

    private fun config(rules: ArrayList<V2rayConfig.RoutingBean.RulesBean> = arrayListOf()) = V2rayConfig(
        log = V2rayConfig.LogBean(),
        inbounds = arrayListOf(),
        outbounds = arrayListOf(),
        routing = V2rayConfig.RoutingBean(domainStrategy = "AsIs", rules = rules),
    )

    private val doh = listOf("https://cloudflare-dns.com/dns-query")

    @Test
    fun inactiveLeavesConfigUntouched() {
        val c = config(
            arrayListOf(V2rayConfig.RoutingBean.RulesBean(network = "udp", outboundTag = AppConfig.TAG_PROXY))
        )
        CoreConfigManager.applyNaiveUdpRouting(false, doh, c)
        assertEquals(1, c.routing.rules.size)
        assertTrue(c.outbounds.isEmpty())
    }

    @Test
    fun hijacksDnsAndSendsRemainingUdpDirect() {
        val c = config()
        CoreConfigManager.applyNaiveUdpRouting(true, doh, c)
        val hijack = c.routing.rules.first()
        assertEquals("dns-out", hijack.outboundTag)
        assertEquals("53", hijack.port)
        assertEquals(listOf("socks", "tun"), hijack.inboundTag)
        assertTrue(c.outbounds.any { it.protocol == "dns" && it.tag == "dns-out" })
        val catchAll = c.routing.rules.last()
        assertEquals("udp", catchAll.network)
        assertEquals(AppConfig.TAG_DIRECT, catchAll.outboundTag)
        assertFalse(
            c.routing.rules.any {
                it.inboundTag?.contains(AppConfig.TAG_DNS) == true && it.outboundTag == AppConfig.TAG_DIRECT
            }
        )
    }

    @Test
    fun udpResolverBypassesNaiveForDnsModule() {
        val c = config(
            arrayListOf(
                V2rayConfig.RoutingBean.RulesBean(
                    inboundTag = arrayListOf(AppConfig.TAG_DNS),
                    outboundTag = AppConfig.TAG_PROXY
                )
            )
        )
        CoreConfigManager.applyNaiveUdpRouting(true, listOf("1.1.1.1"), c)
        val directIdx = c.routing.rules.indexOfFirst {
            it.inboundTag?.contains(AppConfig.TAG_DNS) == true && it.outboundTag == AppConfig.TAG_DIRECT
        }
        val proxyIdx = c.routing.rules.indexOfFirst {
            it.inboundTag?.contains(AppConfig.TAG_DNS) == true && it.outboundTag == AppConfig.TAG_PROXY
        }
        assertTrue(directIdx in 0 until proxyIdx)
    }

    @Test
    fun keepsExistingHijackAndDnsOutSingle() {
        val c = config(
            arrayListOf(
                V2rayConfig.RoutingBean.RulesBean(inboundTag = arrayListOf("socks"), outboundTag = "dns-out", port = "53")
            )
        )
        c.outbounds.add(
            V2rayConfig.OutboundBean(protocol = "dns", tag = "dns-out", settings = null, streamSettings = null, mux = null)
        )
        CoreConfigManager.applyNaiveUdpRouting(true, doh, c)
        assertEquals(1, c.routing.rules.count { it.outboundTag == "dns-out" && it.port == "53" })
        assertEquals(1, c.outbounds.count { it.protocol == "dns" && it.tag == "dns-out" })
    }

    @Test
    fun userUdpRuleKeepsPriorityOverCatchAll() {
        val userRule = V2rayConfig.RoutingBean.RulesBean(network = "udp", outboundTag = AppConfig.TAG_PROXY)
        val c = config(arrayListOf(userRule))
        CoreConfigManager.applyNaiveUdpRouting(true, doh, c)
        assertTrue(c.routing.rules.indexOf(userRule) < c.routing.rules.lastIndex)
    }
}