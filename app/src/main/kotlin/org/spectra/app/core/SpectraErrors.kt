package org.spectra.app.core

import android.content.Context
import org.spectra.app.R

object SpectraErrors {
    private lateinit var app: Context

    fun attach(context: Context) {
        app = context.applicationContext
    }

    fun localize(raw: String?): String {
        val text = raw.orEmpty()
        if (text.isBlank()) return app.getString(R.string.err_generic)
        val id = exact[text] ?: partial.firstOrNull { text.contains(it.first) }?.second ?: return text
        return app.getString(id)
    }

    private val exact = mapOf(
        "wrong passphrase" to R.string.err_wrong_passphrase,
        "Spectra is locked" to R.string.err_locked,
        "you blocked this node" to R.string.err_blocked,
        "you blocked this node. Unblock it on the Peers page first" to R.string.err_blocked,
        "that's your own address" to R.string.err_own_address,
        "that's this node" to R.string.err_own_address,
        "that address is this node" to R.string.err_own_address,
        "Spectra hasn't started yet" to R.string.err_not_started,
        "This pin is no longer in your cache" to R.string.err_pin_gone,
        "This person is no longer in your peers" to R.string.err_peer_gone,
        "a board needs a title" to R.string.err_board_title,
        "A board needs a title." to R.string.err_board_title,
        "Pick a board or type a name for a new one." to R.string.err_pick_board,
        "Pick the board to keep and at least one board to merge into it." to R.string.err_merge_pick,
        "pick at least one other board to merge in" to R.string.err_merge_pick,
        "no such board" to R.string.err_board_missing,
        "no such image" to R.string.err_image_missing,
        "not in your library" to R.string.err_image_missing,
        "That image isn't in your library" to R.string.err_image_missing,
        "That image isn't valid" to R.string.err_image_invalid,
        "not an image hash" to R.string.err_image_invalid,
        "That person isn't known here" to R.string.err_person_unknown,
        "Spectra hit an internal error" to R.string.err_internal,
        "that node answered for a different address" to R.string.err_other_identity,
        "the node at that address claimed to be somewhere else" to R.string.err_other_identity,
        "a different persona answered at that address" to R.string.err_other_identity,
        "that isn't a Spectra address, node key, .b32.i2p address or I2P name" to R.string.err_bad_address,
        "not a valid .b32.i2p address" to R.string.err_bad_address,
        "expected an I2P address ending in .b32.i2p" to R.string.err_bad_address,
        "not an I2P address" to R.string.err_bad_address,
        "keys are already protected" to R.string.err_already_protected,
        "not a Spectra node" to R.string.err_no_answer,
    )

    private val partial = listOf(
        "unlock Spectra to connect" to R.string.err_locked,
        "still connecting to I2P" to R.string.address_waiting,
        "use at least " to R.string.err_passphrase_short,
        "can't be reached over I2P" to R.string.err_unreachable,
        "I2P timed out reaching" to R.string.err_unreachable,
        "I2P couldn't find that address" to R.string.err_unreachable,
        "The I2P router address isn't right" to R.string.err_bad_router_address,
        "The HTTP proxy address isn't right" to R.string.err_bad_proxy,
        "could not open the key vault" to R.string.err_vault,
        "vault is damaged" to R.string.err_damaged,
        " is damaged" to R.string.err_damaged,
        "is corrupt on disk" to R.string.err_damaged,
        "could not decode" to R.string.err_unreadable,
        "does not match its hash" to R.string.err_corrupt,
        "its SHA-256" to R.string.err_corrupt,
        "has the wrong length" to R.string.err_corrupt,
        "signed by someone else" to R.string.err_corrupt,
        "author does not match signing key" to R.string.err_corrupt,
        "did not say hello" to R.string.err_no_answer,
    )
}
