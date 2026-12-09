package com.v2ray.ang.core

import android.content.Context
import com.v2ray.ang.AppConfig
import com.v2ray.ang.dto.CoreConfigContext
import com.v2ray.ang.dto.entities.ProfileEntry
import com.v2ray.ang.dto.entities.ProfileItem
import com.v2ray.ang.enums.BalancerStrategyType
import com.v2ray.ang.enums.CoreResolvedType
import com.v2ray.ang.enums.EConfigType
import com.v2ray.ang.extension.isComplexType
import com.v2ray.ang.handler.MmkvManager
import com.v2ray.ang.handler.SettingsManager
import com.v2ray.ang.olcrtc.OlcOptions
import com.v2ray.ang.openflux.OfOptions
import com.v2ray.ang.util.LogUtil
import com.v2ray.ang.util.Utils

/**
 * Build runtime context from the selected profile.
 *
 * All outbound type analysis is completed here for both the selected profile
 * and routing targets. Custom profiles are returned immediately without
 * entering the normal analysis flow.
 */
object CoreConfigContextBuilder {

    /**
     * Load one profile and produce a fully analyzed context.
     *
     * Null is returned only when the selected profile cannot be loaded.
     */
    fun build(context: Context, guid: String): CoreConfigContext? {
        val config = MmkvManager.decodeServerConfig(guid) ?: return null

        // CUSTOM: return immediately — CoreConfigManager handles this path on its own.
        if (config.configType == EConfigType.CUSTOM) {
            return CoreConfigContext(context = context, guid = guid, isCustom = true)
        }

        // Step 1: Resolve the main outbound (always tag = TAG_PROXY).
        val primaryResolvedOutbound = resolveOutbound(AppConfig.TAG_PROXY, ProfileEntry(guid, config)) ?: run {
            LogUtil.e(AppConfig.TAG, "Failed to resolve main outbound for '${config.remarks}'")
            return null
        }

        // Step 2: Resolve all non-builtin routing outbound tags.
        val routingResolvedOutbounds = resolveRoutingOutbounds()
        val resolvedOutbounds = listOf(primaryResolvedOutbound) + routingResolvedOutbounds
        val fallbackResolvedOutbounds = resolveFallbackOutbounds(resolvedOutbounds)
        val routingDomainRules = collectRoutingDomainRulesForDns()
        val routingRegion = calculateRoutingRegionForDns()

        return CoreConfigContext(
            context = context,
            guid = guid,
            routingRegion = routingRegion,
            resolvedOutbounds = resolvedOutbounds + fallbackResolvedOutbounds,
            routingDomainRules = routingDomainRules,
        )
    }

    /**
     * Resolve one outbound target into a normalized outbound entry.
     *
     * Custom profiles are ignored at this stage and produce no entry.
     */
    private fun resolveOutbound(tag: String, entry: ProfileEntry): CoreConfigContext.ResolvedOutbound? {
        if (entry.profile.configType == EConfigType.CUSTOM) {
            return null
        }

        val (resolvedEntries, resolvedType) = when (entry.profile.configType) {
            EConfigType.POLICYGROUP -> Pair(
                resolvePolicyGroupEntries(entry),
                CoreResolvedType.POLICYGROUP,
            )

            EConfigType.PROXYCHAIN -> {
                val chainEntries = resolveProxyChainEntries(entry)
                val type = if (chainEntries.size <= 1) CoreResolvedType.NORMAL else CoreResolvedType.PROXYCHAIN
                Pair(chainEntries, type)
            }

            // olcrtc-proxy seam: a profile carries its endpoints in the room list, not in
            // subscription neighbours, so it resolves on its own. Several rooms become several
            // outbounds behind one balancer ([CoreResolvedType.BALANCED]); one room stays a
            // plain single outbound.
            EConfigType.OLCRTC -> {
                val roomEntries = resolveOlcRoomEntries(entry)
                val type = if (roomEntries.size <= 1) CoreResolvedType.NORMAL else CoreResolvedType.BALANCED
                Pair(roomEntries, type)
            }

            else -> {
                val chainEntries = resolveProxyChainEntriesFromGroup(entry)
                val type = if (chainEntries.size <= 1) CoreResolvedType.NORMAL else CoreResolvedType.PROXYCHAIN
                Pair(chainEntries, type)
            }
        }

        return CoreConfigContext.ResolvedOutbound(
            tag = tag,
            entry = entry,
            resolvedEntries = resolvedEntries,
            resolvedType = resolvedType,
        )
    }

    /**
     * Collect and resolve non-builtin routing targets from enabled rules.
     *
     * Invalid or empty targets are skipped and handled by fallback logic later.
     */
    private fun resolveRoutingOutbounds(): List<CoreConfigContext.ResolvedOutbound> {
        val rulesetItems = MmkvManager.decodeRoutingRulesets() ?: return emptyList()
        val resolvedOutbounds = mutableListOf<CoreConfigContext.ResolvedOutbound>()
        val processedTags = mutableSetOf<String>()

        try {
            rulesetItems
                .filter { it.enabled }
                .mapNotNull { it.outboundTag.takeIf { tag -> tag.isNotBlank() } }
                .filter { tag -> tag !in AppConfig.BUILTIN_OUTBOUND_TAGS }
                .distinct()
                .forEach { tag ->
                    if (tag in processedTags) {
                        return@forEach
                    }
                    processedTags.add(tag)

                    try {
                        val entry = SettingsManager.getProfileEntryViaRemarks(tag) ?: run {
                            LogUtil.w(AppConfig.TAG, "Routing tag '$tag' has no matching profile — will fall back to proxy at routing time")
                            return@forEach
                        }
                        val resolvedOutbound = resolveOutbound(tag, entry) ?: run {
                            LogUtil.w(AppConfig.TAG, "Cannot use CUSTOM profile as routing outbound for tag '$tag', skipping")
                            return@forEach
                        }
                        if (resolvedOutbound.resolvedEntries.isEmpty()) {
                            LogUtil.w(AppConfig.TAG, "Routing outbound '$tag' resolved to empty list, skipping")
                            return@forEach
                        }
                        resolvedOutbounds.add(resolvedOutbound)
                        LogUtil.d(AppConfig.TAG, "Resolved routing outbound: tag='$tag', type='${resolvedOutbound.resolvedType}', profiles=${resolvedOutbound.resolvedEntries.size}")
                    } catch (e: Exception) {
                        LogUtil.e(AppConfig.TAG, "Failed to resolve routing outbound for tag '$tag', skipping", e)
                    }
                }
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve routing outbounds from rulesets", e)
        }

        return resolvedOutbounds
    }

    /**
     * Expand an OLCRTC profile into one entry per carrier room.
     *
     * Every room becomes its own endpoint, so one profile can balance traffic across several
     * tunnels (see docs/olcrtc/DESIGN.md §10). A profile without a key cannot build any
     * endpoint and stays as it is, so the build-side refusal stays in one place. Returns the
     * entry unchanged for a single room, which keeps the ordinary one-outbound path.
     */
    private fun resolveOlcRoomEntries(entry: ProfileEntry): List<ProfileEntry> {
        if (entry.profile.olcKey.isNullOrBlank()) return listOf(entry)
        val rooms = OlcOptions.rooms(entry.profile)
        if (rooms.size > OlcOptions.MAX_ROOMS) {
            LogUtil.w(
                AppConfig.TAG,
                "OLCRTC profile '${entry.profile.remarks}' lists ${rooms.size} rooms; " +
                    "using the first ${OlcOptions.MAX_ROOMS}"
            )
        }
        return OlcOptions.roomProfiles(entry.profile).map { ProfileEntry(entry.guid, it) }
    }

    private fun resolvePolicyGroupEntries(entry: ProfileEntry): List<ProfileEntry> {
        try {
            val serverList = MmkvManager.decodeAllServerList()
            return serverList
                .asSequence()
                .mapNotNull { id -> MmkvManager.decodeServerConfig(id)?.let { ProfileEntry(id, it) } }
                .filter {
                    val subscriptionId = entry.profile.policyGroupSubscriptionId
                    if (subscriptionId.isNullOrBlank()) {
                        true
                    } else {
                        it.profile.subscriptionId == subscriptionId
                    }
                }
                .filter {
                    val filter = entry.profile.policyGroupFilter
                    if (filter.isNullOrBlank()) {
                        true
                    } else {
                        try {
                            Regex(filter).containsMatchIn(it.profile.remarks)
                        } catch (_: Exception) {
                            it.profile.remarks.contains(filter)
                        }
                    }
                }
                .filter { profileReachesOutbound(it.profile) }
                .filter { !it.profile.configType.isComplexType() && admitsAsOutboundMember(it) }
                .toList()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve policy group profiles for '${entry.profile.remarks}'", e)
            return listOf(entry)
        }
    }

    /**
     * True when the profile names something [CoreOutboundBuilder] can turn into an outbound.
     *
     * Most transports need a dialable server (an IP or a URL). An OLCRTC profile keeps the
     * conference room list in `olcRoom`; its `server` field is the first room for display only,
     * and a profile added by hand may leave it empty. Its outbound dials the local SOCKS hop
     * that [com.v2ray.ang.olcrtc.OlcOutbound] registers, so a room plus a key is what
     * qualifies. Without this branch a group or chain silently drops every OLCRTC member - the
     * room id is neither an IP nor a URL.
     */
    internal fun profileReachesOutbound(profile: ProfileItem): Boolean {
        if (profile.configType == EConfigType.OLCRTC) {
            return !profile.olcKey.isNullOrBlank() && OlcOptions.rooms(profile).isNotEmpty()
        }
        // openflux-proxy seam: the carrier resource is the endpoint and `server` is display only;
        // the direct carrier additionally needs the session secret both peers share.
        if (profile.configType == EConfigType.OPENFLUX) {
            if (OfOptions.url(profile).isBlank()) return false
            return OfOptions.transport(profile) != OfOptions.DIRECT_TRANSPORT ||
                OfOptions.key(profile) != null
        }
        val server = profile.server
        if (server.isNullOrBlank()) return false
        return Utils.isPureIpAddress(server) || Utils.isValidUrl(server)
    }

    /**
     * True when the profile can be reached through an Xray outbound inside a group or chain.
     *
     * A CSQTT profile owns the VPN TUN itself and Xray runs only as a lifecycle anchor for it,
     * so it has no outbound a group member or chain hop could route through: admitting it would
     * send that traffic direct instead of through a tunnel (see [CoreOutboundBuilder], which
     * refuses the same profile on the build side).
     */
    private fun admitsAsOutboundMember(entry: ProfileEntry): Boolean {
        if (entry.profile.configType != EConfigType.CSQTT) return true
        LogUtil.w(
            AppConfig.TAG,
            "CSQTT profile '${entry.profile.remarks}' owns the VPN TUN and cannot join a group or " +
                "chain as an outbound, skipping"
        )
        return false
    }

    private fun resolveProxyChainEntries(entry: ProfileEntry): List<ProfileEntry> {
        val chainRemarks = entry.profile.proxyChainProfileList
        if (chainRemarks.isNullOrEmpty()) {
            return listOf(entry)
        }

        try {
            return chainRemarks
                .asSequence()
                .mapNotNull { remark -> SettingsManager.getProfileEntryViaRemarks(remark) }
                .filter { profileReachesOutbound(it.profile) }
                .filter { !it.profile.configType.isComplexType() && admitsAsOutboundMember(it) }
                .toList()
                .reversed()
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve proxy chain profiles for '${entry.profile.remarks}'", e)
            return listOf(entry)
        }
    }

    /**
     * Resolve chain nodes from subscription neighbors in order: next, current, prev.
     *
     * When no chain is available, return a single-node result.
     */
    private fun resolveProxyChainEntriesFromGroup(entry: ProfileEntry): List<ProfileEntry> {
        if (entry.profile.subscriptionId.isEmpty()) {
            return listOf(entry)
        }

        try {
            val subItem = MmkvManager.decodeSubscription(entry.profile.subscriptionId) ?: return listOf(entry)
            val resolved = mutableListOf<ProfileEntry>()
            SettingsManager.getProfileEntryViaRemarks(subItem.nextProfile)?.let { resolved.add(it) }
            resolved.add(entry)
            SettingsManager.getProfileEntryViaRemarks(subItem.prevProfile)?.let { resolved.add(it) }
            return resolved
        } catch (e: Exception) {
            LogUtil.e(AppConfig.TAG, "Failed to resolve proxy chain from group for '${entry.profile.remarks}'", e)
            return listOf(entry)
        }
    }

    /**
     * Collect enabled routing domain rules in original order for DNS segmentation.
     *
     * outbounds are normalized into three tags only: proxy / direct / block.
     */
    private fun collectRoutingDomainRulesForDns(): List<CoreConfigContext.RoutingDomainRule> {
        val rulesetItems = MmkvManager.decodeRoutingRulesets() ?: return emptyList()
        val result = mutableListOf<CoreConfigContext.RoutingDomainRule>()

        rulesetItems
            .asSequence()
            .filter { it.enabled }
            .filter { !it.domain.isNullOrEmpty() }
            .forEach { rule ->
                val normalizedOutboundTag = when (rule.outboundTag) {
                    AppConfig.TAG_DIRECT -> AppConfig.TAG_DIRECT
                    AppConfig.TAG_BLOCKED -> AppConfig.TAG_BLOCKED
                    else -> AppConfig.TAG_PROXY
                }
                result.add(
                    CoreConfigContext.RoutingDomainRule(
                        domain = rule.domain.orEmpty(),
                        outboundTag = normalizedOutboundTag
                    )
                )
            }

        return result
    }

    private fun calculateRoutingRegionForDns(): String? {
        val rulesetItems = MmkvManager.decodeRoutingRulesets()?.filter { it.enabled } ?: return null
        if (rulesetItems.size < 2) {
            return null
        }

        val (secondLast, last) = rulesetItems.takeLast(2).let {
            it.getOrNull(0) to it.getOrNull(1)
        }
        if (secondLast?.outboundTag != AppConfig.TAG_DIRECT
            || last?.outboundTag != AppConfig.TAG_DIRECT
        ) {
            return null
        }
        val secondLastValue = secondLast.ip?.takeIf { it.size == 1 && it[0].startsWith("geoip:") }?.get(0)?.substringAfter("geoip:")
        val lastValue = last.domain?.takeIf { it.size == 1 && it[0].startsWith("geosite:") }?.get(0)?.substringAfter("geosite:")
        val region = if (secondLastValue != null && lastValue != null) {
            if (secondLastValue == lastValue) {
                secondLastValue
            } else {
                null
            }
        } else {
            null
        }
        return region
    }

    /**
     * Resolve and collect fallback outbounds from all POLICYGROUP nodes.
     *
     * Fallback targets must not overlap with already resolved tags or builtin tags.
     */
    private fun resolveFallbackOutbounds(resolvedOutbounds: List<CoreConfigContext.ResolvedOutbound>): List<CoreConfigContext.ResolvedOutbound> {
        return resolvedOutbounds
            .asSequence()
            .filter { it.resolvedType == CoreResolvedType.POLICYGROUP }
            .filter { BalancerStrategyType.from(it.entry.profile.policyGroupType).supportsObservatory && it.entry.profile.policyGroupTestOutbounds != false }
            .mapNotNull { it.entry.profile.policyGroupFallbackTag }
            .filter { it !in AppConfig.BUILTIN_OUTBOUND_TAGS && resolvedOutbounds.none { outbound -> outbound.tag == it } }
            .distinct()
            .mapNotNull { tag ->
                SettingsManager.getProfileEntryViaRemarks(tag)
                    ?.takeUnless { it.profile.configType == EConfigType.CUSTOM || it.profile.configType == EConfigType.POLICYGROUP }
                    ?.let { resolveOutbound(tag, it) }
            }
            .toList()
    }
}
