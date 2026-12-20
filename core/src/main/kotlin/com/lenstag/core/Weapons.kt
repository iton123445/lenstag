package com.lenstag.core

data class Weapon(
    val name: String,
    val damage: Int,
    val magSize: Int,
    val fireIntervalMs: Long,
    val reloadMs: Long,
    /** Automatic weapons keep firing while the trigger is held. */
    val automatic: Boolean,
)

object Weapons {
    val PISTOL = Weapon("Pistol", damage = 25, magSize = 10, fireIntervalMs = 300, reloadMs = 1500, automatic = false)
    val RIFLE = Weapon("Rifle", damage = 10, magSize = 30, fireIntervalMs = 160, reloadMs = 2500, automatic = true)
    val ALL = listOf(PISTOL, RIFLE)

    /** Shots to the head do this many times the normal damage. */
    const val HEADSHOT_MULTIPLIER = 2

    fun byName(name: String): Weapon = ALL.firstOrNull { it.name == name } ?: PISTOL

    fun damageFor(weapon: Weapon, headshot: Boolean) =
        if (headshot) weapon.damage * HEADSHOT_MULTIPLIER else weapon.damage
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
