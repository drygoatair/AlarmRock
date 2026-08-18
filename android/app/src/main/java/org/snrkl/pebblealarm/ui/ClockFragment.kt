package org.snrkl.pebblealarm.ui

import android.os.Bundle
import android.graphics.Color
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import androidx.core.view.MenuProvider
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.clock.WorldClockAdapter
import org.snrkl.pebblealarm.clock.WorldClockStore
import org.snrkl.pebblealarm.clock.formatClockWithSeconds
import org.snrkl.pebblealarm.clock.zoneDisplayName
import org.snrkl.pebblealarm.clock.zoneRegion
import org.snrkl.pebblealarm.databinding.FragmentClockBinding
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The Clock tab: live local time plus the user's world clocks.
 *
 * Nothing is cached — every tick reads the current instant and each zone's offset at that
 * instant, so DST changes on either side are picked up without any special handling.
 */
class ClockFragment : Fragment() {

    private var _binding: FragmentClockBinding? = null
    private val binding get() = _binding!!

    private lateinit var adapter: WorldClockAdapter
    private var sortActionView: View? = null

    private val dateFormatter = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.getDefault())

    private val tick = object : Runnable {
        override fun run() {
            val b = _binding ?: return
            renderLocal()
            adapter.refreshVisible(b.recyclerClocks)
            b.root.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentClockBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val ctx = requireContext().applicationContext
        WorldClockStore.load(ctx)

        adapter = WorldClockAdapter()
        binding.recyclerClocks.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerClocks.adapter = adapter

        attachDragToReorder(ctx)
        binding.fabAddClock.setOnClickListener { promptForCity() }
        setUpMenu(ctx)

        viewLifecycleOwner.lifecycleScope.launch {
            WorldClockStore.zones.collect { zones ->
                adapter.submitList(zones)
                binding.clocksEmpty.visibility = if (zones.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    override fun onStart() {
        super.onStart()
        renderLocal()
        binding.root.postDelayed(tick, TICK_MS)
    }

    override fun onStop() {
        super.onStop()
        _binding?.root?.removeCallbacks(tick)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding?.root?.removeCallbacks(tick)
        sortActionView = null
        _binding = null
    }

    /**
     * Toolbar action to put the list back into GMT-offset order.
     *
     * Needed because dragging a row switches the list to manual arrangement permanently — without
     * a way back, a single accidental drag would strand the user with an order they cannot undo.
     */
    private fun setUpMenu(ctx: android.content.Context) {
        requireActivity().addMenuProvider(object : MenuProvider {
            override fun onCreateMenu(menu: Menu, menuInflater: MenuInflater) {
                menuInflater.inflate(R.menu.clock_menu, menu)
                val action = menu.findItem(R.id.action_sort_offset)?.actionView ?: return
                action.setOnClickListener { WorldClockStore.sortByOffset(ctx) }
                sortActionView = action
                applySortState(WorldClockStore.sortedByOffset.value)
            }

            override fun onMenuItemSelected(item: MenuItem): Boolean = false
        }, viewLifecycleOwner, Lifecycle.State.RESUMED)

        viewLifecycleOwner.lifecycleScope.launch {
            WorldClockStore.sortedByOffset.collect { applySortState(it) }
        }
    }

    /**
     * Two clearly distinct states, because "is this list sorted?" was previously unanswerable
     * from the screen: solid white with a filled background while in GMT order, dimmed and flat
     * once the user has dragged a row into a custom arrangement.
     */
    private fun applySortState(sorted: Boolean) {
        val view = sortActionView ?: return
        val label = view.findViewById<TextView>(R.id.sort_utc)
        val icon = view.findViewById<ImageView>(R.id.sort_icon)
        val tint = if (sorted) Color.WHITE else Color.argb(120, 255, 255, 255)
        label.setTextColor(tint)
        icon.setColorFilter(tint)
        view.alpha = if (sorted) 1f else 0.85f
        view.contentDescription =
            getString(if (sorted) R.string.clock_sorted_gmt else R.string.clock_sorted_manual)
    }

    /**
     * Long-press-and-drag a row to re-order.
     *
     * The new order is stored verbatim, so a manual arrangement is not silently undone by the
     * offset sort that new cities are inserted with.
     */
    private fun attachDragToReorder(ctx: android.content.Context) {
        attachRowGestures(
            recycler = binding.recyclerClocks,
            onDelete = { pos ->
                val zoneId = adapter.currentList.getOrNull(pos) ?: return@attachRowGestures
                WorldClockStore.remove(ctx, zoneId)
                Snackbar.make(binding.root, R.string.clock_deleted, Snackbar.LENGTH_LONG)
                    .setAction(R.string.undo) { WorldClockStore.add(ctx, zoneId) }
                    .show()
            },
            onMove = { from, to -> WorldClockStore.move(ctx, from, to) }
        )
    }

    private fun renderLocal() {
        val b = _binding ?: return
        val now = ZonedDateTime.now()
        b.localTime.text = formatClockWithSeconds(now.hour, now.minute, now.second)
        b.localDate.text = now.format(dateFormatter)
    }

    /**
     * City picker.
     *
     * There are ~600 IANA zones, which is far too many for a plain list, so this is a
     * type-to-filter field. The `Etc` zones and the legacy single-word ids (EST, GMT0, …) are
     * excluded: they are aliases and offsets rather than places, and showing them alongside real
     * cities makes the list harder to search, not more capable.
     */
    private fun promptForCity() {
        val zones = ZoneId.getAvailableZoneIds()
            .filter { '/' in it && !it.startsWith("Etc/") && !it.startsWith("SystemV/") }
            .sortedBy { zoneDisplayName(it) }
        val labels = zones.map { "${zoneDisplayName(it)} — ${zoneRegion(it)}" }

        val view = layoutInflater.inflate(R.layout.dialog_city_picker, null)
        val input = view.findViewById<MaterialAutoCompleteTextView>(R.id.city_input)
        input.setAdapter(ArrayAdapter(requireContext(),
            android.R.layout.simple_dropdown_item_1line, labels))
        input.threshold = 1

        val dialog = MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.clock_pick_title)
            .setView(view)
            .setNegativeButton(android.R.string.cancel, null)
            .create()

        input.setOnItemClickListener { _, _, position, _ ->
            // The adapter filters as you type, so `position` indexes the filtered list — resolve
            // through the shown text rather than into `zones`, which is still unfiltered.
            val chosen = (input.adapter.getItem(position) as? String) ?: return@setOnItemClickListener
            zones.getOrNull(labels.indexOf(chosen))?.let {
                WorldClockStore.add(requireContext().applicationContext, it)
            }
            dialog.dismiss()
        }
        dialog.show()
    }

    private companion object {
        /** The local readout shows seconds, so it needs sub-second refresh to look alive. */
        const val TICK_MS = 250L
    }
}
