package com.lenstag.core

data class Weapon(
    val name: String,
    val damage: Int,
    val magSize: Int,
    val fireIntervalMs: Long,
    val reloadMs: Long,
    /** Automatic weapons keep firing while the trigger is held. */
    val automatic: Boolean,
    /** How far the camera zooms when aiming down the sights. */
    val zoom: Float = 1.5f,
)

object Weapons {
    val PISTOL = Weapon("Pistol", damage = 25, magSize = 10, fireIntervalMs = 300, reloadMs = 1500, automatic = false, zoom = 1.5f)
    val RIFLE = Weapon("Rifle", damage = 10, magSize = 30, fireIntervalMs = 160, reloadMs = 2500, automatic = true, zoom = 2.2f)
    /** Huge damage up close, weak from far away. */
    val SHOTGUN = Weapon("Shotgun", damage = 50, magSize = 6, fireIntervalMs = 850, reloadMs = 3000, automatic = false, zoom = 1.3f)
    /** Strong but slow, and only at full power when scoped. */
    val SNIPER = Weapon("Sniper", damage = 80, magSize = 5, fireIntervalMs = 1500, reloadMs = 3200, automatic = false, zoom = 4f)
    val ALL = listOf(PISTOL, RIFLE, SHOTGUN, SNIPER)

    /** Damage multiplier while on a kill streak of 3 or more. */
    const val STREAK_BOOST = 1.25f
    /** A shotgun at the longest range still does this share of its damage. */
    const val SHOTGUN_FAR_SHARE = 0.3f

    /** Shots to the head do this many times the normal damage. */
    const val HEADSHOT_MULTIPLIER = 2

    fun byName(name: String): Weapon = ALL.firstOrNull { it.name == name } ?: PISTOL

    /**
     * How close the target is, 0 (far) to 1 (point blank), from how much of the
     * picture their body fills top to bottom.
     */
    fun closeness(bodyHeightFraction: Float) = ((bodyHeightFraction - 0.2f) / 0.5f).coerceIn(0f, 1f)

    /**
     * Damage for one hit. [scoped]: aiming down the sights (the sniper does half without).
     * [closeness]: see [closeness]; only the shotgun cares. [boosted]: on a kill streak.
     */
    fun damageFor(
        weapon: Weapon,
        headshot: Boolean,
        scoped: Boolean = false,
        closeness: Float = 1f,
        boosted: Boolean = false,
    ): Int {
        var d = weapon.damage.toFloat()
        if (weapon == SHOTGUN) d *= SHOTGUN_FAR_SHARE + (1 - SHOTGUN_FAR_SHARE) * closeness.coerceIn(0f, 1f)
        if (weapon == SNIPER && !scoped) d /= 2
        if (headshot) d *= HEADSHOT_MULTIPLIER
        if (boosted) d *= STREAK_BOOST
        return kotlin.math.round(d).toInt().coerceAtLeast(1)
    }
}

/** Ammo, fire-rate and reload bookkeeping for the weapon in your hand. */
class WeaponState(val weapon: Weapon) {
    var ammo: Int = weapon.magSize
        private set
    private var reloadDoneAt = -1L
    private var lastShotAt = Long.MIN_VALUE / 2

    fun isReloading(now: Long): Boolean {
        finishReloadIfDue(now)
        return reloadDoneAt >= 0
    }

    /** 0..1 progress of the running reload, or null when not reloading. */
    fun reloadProgress(now: Long): Float? {
        if (!isReloading(now)) return null
        val start = reloadDoneAt - weapon.reloadMs
        return ((now - start).toFloat() / weapon.reloadMs).coerceIn(0f, 1f)
    }

    /** Returns true when a shot was fired. An empty magazine reloads automatically. */
    fun tryFire(now: Long): Boolean {
        if (isReloading(now)) return false
        if (ammo <= 0) {
            startReload(now)
            return false
        }
        if (now - lastShotAt < weapon.fireIntervalMs) return false
        lastShotAt = now
        ammo--
        return true
    }

    /** Full magazine at once (used when respawning). */
    fun refill() {
        ammo = weapon.magSize
        reloadDoneAt = -1
    }

    fun startReload(now: Long) {
        if (isReloading(now) || ammo == weapon.magSize) return
        reloadDoneAt = now + weapon.reloadMs
    }

    private fun finishReloadIfDue(now: Long) {
        if (reloadDoneAt in 0..now) {
            ammo = weapon.magSize
            reloadDoneAt = -1
        }
    }
}
