package org.lazywizard.console.overlay.v2.panels

import com.fs.starfarer.api.Global
import com.fs.starfarer.api.SettingsAPI
import com.fs.starfarer.api.campaign.CampaignFleetAPI
import com.fs.starfarer.api.campaign.PlanetAPI
import com.fs.starfarer.api.campaign.SectorEntityToken
import com.fs.starfarer.api.campaign.econ.MarketAPI
import com.fs.starfarer.api.combat.ShipAPI
import com.fs.starfarer.api.combat.ShipHullSpecAPI
import com.fs.starfarer.api.loading.WithSourceMod
import org.lazywizard.console.BaseCommand.CommandContext

internal data class EntityRow(
    val name: String, val id: String, val kind: String, val source: String = "",
    val sprite: String? = null, val detail: String = ""
) {
    private val searchable = "$name $id $kind $source $detail".lowercase()
    fun matches(terms: List<String>) = terms.all { searchable.contains(it) }
}

internal data class EntityPage(
    val title: String, val rows: List<EntityRow>, val description: String = "", val sprite: String? = null
)

/** Only strings and asset paths are cached. Resolve sprites for the selected row on demand. */
internal object EntityCatalog {
    private fun source(spec: WithSourceMod): String =
        spec.sourceMod?.name?.takeIf { it.isNotBlank() } ?: "Base game / unknown"

    private fun <T> read(items: Collection<T>, convert: (T) -> EntityRow): List<EntityRow> {
        val rows = ArrayList<EntityRow>()
        var skipped = 0
        for (item in items) {
            try {
                val row = convert(item)
                if (row.id.isNotBlank()) rows.add(row)
            } catch (e: RuntimeException) {
                // A missing name or malformed spec should not disable the rest of the catalog.
                skipped++
            }
        }
        if (skipped > 0) Global.getLogger(EntityCatalog::class.java).warn("Skipped $skipped unreadable console picker entries")
        return rows.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { row: EntityRow -> row.name }.thenBy { it.id })
    }

    fun pages(settings: SettingsAPI): List<EntityPage> {
        val ships = read(settings.allShipHullSpecs) {
            EntityRow(it.hullName ?: it.hullId, it.hullId, "Ship", source(it), it.spriteName,
                listOfNotNull(it.hullSize?.name, it.manufacturer).joinToString(" / "))
        }
        val weapons = read(settings.allWeaponSpecs) {
            EntityRow(it.weaponName ?: it.weaponId, it.weaponId, "Weapon", source(it),
                it.turretSpriteName ?: it.hardpointSpriteName,
                listOfNotNull(it.size?.name, it.type?.name, it.damageType?.name).joinToString(" / "))
        }
        val items = read(settings.allCommoditySpecs) {
            EntityRow(it.name ?: it.id, it.id, "Commodity", source(it), it.iconName)
        }
        val specials = read(settings.allSpecialItemSpecs) {
            EntityRow(it.name ?: it.id, it.id, "Special", source(it), it.iconName)
        }
        val hullmods = read(settings.allHullModSpecs) {
            EntityRow(it.displayName ?: it.id, it.id, "Hullmod", source(it), it.spriteName)
        }
        val categories = listOf(EntityPage("Ships", ships), EntityPage("Weapons", weapons),
            EntityPage("Commodities", items), EntityPage("Special items", specials), EntityPage("Hullmods", hullmods))
        return listOf(EntityPage("All", categories.flatMap { it.rows })) + categories
    }

    fun category(command: String) = when (command.lowercase()) {
        "addship", "findship", "spawnderelict" -> "Ships"
        "addweapon" -> "Weapons"
        "additem" -> "Commodities"
        "addspecial" -> "Special items"
        "addhullmod" -> "Hullmods"
        else -> "All"
    }
}

internal object EntityInspector {
    // Capture these before the console's placeholder dialog changes the campaign UI.
    class Targets(val hover: SectorEntityToken?, val interacting: SectorEntityToken?, val market: MarketAPI?)

    fun capture(): Targets? {
        val sector = Global.getSector() ?: return null
        return try {
            Targets(sector.mousedOverEntity, sector.campaignUI?.currentInteractionDialog?.interactionTarget,
                sector.currentlyOpenMarket)
        } catch (e: RuntimeException) {
            Global.getLogger(EntityInspector::class.java).warn("Campaign selection unavailable", e)
            null
        }
    }

    private fun MutableList<EntityRow>.field(label: String, value: String?, detail: String? = null) {
        if (!value.isNullOrBlank()) add(EntityRow(label, value, "", detail.orEmpty()))
    }

    private fun MutableList<EntityRow>.hull(spec: ShipHullSpecAPI?) {
        if (spec == null) return
        field("Hull ID", spec.hullId, spec.hullName)
        if (spec.baseHullId != spec.hullId) field("Base hull", spec.baseHullId)
        field("Source mod", spec.sourceMod?.id, spec.sourceMod?.name)
    }

    private fun shipPage(label: String, ship: ShipAPI): EntityPage {
        val spec = ship.hullSpec
        val rows = mutableListOf<EntityRow>()
        rows.hull(spec)
        rows.field("Variant", ship.variant?.hullVariantId)
        rows.field("Combat ship", ship.id)
        rows.field("Fleet member", ship.fleetMemberId)
        val name = ship.name ?: spec?.hullName ?: "Ship"
        return EntityPage("$label / $name", rows,
            "Hull ${(ship.hullLevel * 100).toInt()}%    Flux ${(ship.fluxLevel * 100).toInt()}%", spec?.spriteName)
    }

    private fun campaignPage(label: String, token: SectorEntityToken?, market: MarketAPI?): EntityPage {
        val rows = mutableListOf<EntityRow>()
        val fleet = token as? CampaignFleetAPI
        val planet = token as? PlanetAPI
        val faction = market?.faction ?: token?.faction
        val location = token?.containingLocation ?: market?.containingLocation
        val flagship = fleet?.flagship
        rows.field("Market", market?.id, market?.name)
        rows.field(if (fleet != null) "Fleet" else if (planet != null) "Planet" else "Entity", token?.id, token?.name)
        rows.field("Faction", faction?.id, faction?.displayName)
        rows.field("Location", location?.id, location?.name)
        rows.field("Planet type", planet?.typeId, planet?.spec?.name)
        rows.field("Entity type", token?.customEntityType)
        rows.field("Flagship", flagship?.id, flagship?.shipName)
        rows.hull(flagship?.hullSpec)
        rows.field("Variant", flagship?.variant?.hullVariantId)
        val description = when {
            fleet != null -> "${fleet.fleetData?.numMembers ?: 0} ships    ${fleet.fleetPoints} fleet points"
            market != null -> "Size ${market.size} market"
            else -> planet?.spec?.name ?: token?.customEntityType ?: "Campaign entity"
        }
        val name = token?.name ?: market?.name ?: "Unnamed"
        return EntityPage("$label / $name", rows, description,
            flagship?.hullSpec?.spriteName ?: faction?.crest)
    }

    fun pages(context: CommandContext, targets: Targets?): List<EntityPage> {
        val pages = mutableListOf<EntityPage>()
        if (context.isInCombat) {
            val player = Global.getCombatEngine()?.playerShip
            player?.shipTarget?.let { pages.add(shipPage("Target", it)) }
            if (player != null) pages.add(shipPage("Player ship", player))
        } else if (context.isInCampaign) {
            val sector = Global.getSector()
            val seen = mutableSetOf<SectorEntityToken>()
            fun add(label: String, entity: SectorEntityToken?, market: MarketAPI? = entity?.market) {
                if (entity == null && market == null) return
                if (entity != null && !seen.add(entity)) return
                pages.add(campaignPage(label, entity, market))
            }
            val market = targets?.market
            if (market != null) add("Open market", market.primaryEntity, market)
            add("Interaction", targets?.interacting)
            add("Under cursor", targets?.hover)
            add("Destination", sector.campaignUI?.ultimateCourseTarget)
            add("Player fleet", sector.playerFleet)
        }
        return pages.ifEmpty { listOf(EntityPage("No target available", emptyList())) }
    }
}

/** Keyboard state shared by the ID picker and the read-only inspector. */
internal class EntityBrowser(
    val original: CommandEditor, val inspecting: Boolean, private val pages: List<EntityPage>
) {
    private val category = EntityCatalog.category(original.text.trimStart().substringBefore(' '))
    private var pageIndex = if (inspecting) 0 else pages.indexOfFirst { it.title == category }.coerceAtLeast(0)

    // Complete a partially typed first ID without eating a subsequent quantity. In code,
    // free-form commands and explicit selections insert at the normal editor bounds.
    private val firstArg = if (category != "All" && !original.selected)
        Regex("""^\s*\S+ +([^\s;]+)""").find(original.text)?.groups?.get(1)?.takeIf {
            original.cursor in it.range.first..it.range.last + 1 && it.value.toIntOrNull() == null
        } else null
    val initialQuery = if (inspecting) "" else firstArg?.value.orEmpty()
    val page get() = pages[pageIndex]
    var matches = page.rows
        private set
    var index = 0
        private set
    val current get() = matches.getOrNull(index)
    var message = ""

    init {
        if (initialQuery.isNotEmpty()) filter(initialQuery)
    }

    fun filter(query: String) {
        val text = query.trim().lowercase()
        val terms = text.split(Regex("\\s+"))
        matches = if (text.isEmpty()) page.rows else {
            val filtered = page.rows.filter { it.matches(terms) }
            // Prefer a complete ID or display name over a substring match.
            val exact = filtered.indexOfFirst { it.id.equals(text, true) || it.name.equals(text, true) }
            if (exact > 0) filtered.toMutableList().apply { add(0, removeAt(exact)) } else filtered
        }
        index = 0
        message = ""
    }

    fun cycle(direction: Int, query: String) {
        pageIndex = (pageIndex + direction + pages.size) % pages.size
        filter(query)
    }

    fun move(delta: Int) {
        index = (index + delta).coerceIn(0, matches.lastIndex.coerceAtLeast(0))
        message = ""
    }

    fun insert() {
        val id = current?.id ?: return
        when {
            firstArg != null -> original.replace(id, firstArg.range.first, firstArg.range.last + 1)
            !original.selected && category != "All" && original.cursor == original.text.length &&
                ' ' !in original.text.trimStart() -> original.replace(" $id")
            else -> original.replace(id)
        }
    }

    val firstVisible get() = (index - 2).coerceIn(0, (matches.size - PAGE_SIZE).coerceAtLeast(0))
    val spritePath get() = page.sprite ?: current?.sprite
    val title get() = (if (inspecting) "INSPECT" else "PICK ID") +
        "   ${pageIndex+1}/${pages.size}  ${page.title}    ${if (matches.isEmpty()) 0 else index+1}/${matches.size}"

    companion object { const val PAGE_SIZE = 6 }
}
