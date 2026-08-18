package org.snrkl.pebblealarm.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import org.snrkl.pebblealarm.R
import org.snrkl.pebblealarm.databinding.FragmentStopwatchBinding
import org.snrkl.pebblealarm.stopwatch.LapAdapter
import org.snrkl.pebblealarm.stopwatch.StopwatchViewModel
import org.snrkl.pebblealarm.stopwatch.formatElapsedHundredths
import org.snrkl.pebblealarm.stopwatch.formatElapsedMajor

/**
 * The Stopwatch tab.
 *
 * Holds no timing state — that lives in the activity-scoped [StopwatchViewModel] so a running
 * stopwatch survives switching tabs. This fragment only drives the redraw loop, and only while
 * its view is started, so a stopwatch left running in the background costs nothing to display.
 */
class StopwatchFragment : Fragment() {

    private var _binding: FragmentStopwatchBinding? = null
    private val binding get() = _binding!!

    private val viewModel: StopwatchViewModel by activityViewModels()
    private lateinit var lapAdapter: LapAdapter

    /**
     * False once the user scrolls away from the newest split, true again when they come back.
     *
     * Auto-scrolling a list the user is deliberately reading is the classic way to make a log
     * unusable, so new splits only pull the view when it is already showing the newest.
     */
    private var followNewest = true

    /** ~33ms ≈ 30fps: fast enough that hundredths look continuous, cheap enough to be free. */
    private val tick = object : Runnable {
        override fun run() {
            renderElapsed()
            _binding?.root?.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentStopwatchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        lapAdapter = LapAdapter()
        binding.recyclerLaps.layoutManager = LinearLayoutManager(requireContext())
        binding.recyclerLaps.adapter = lapAdapter
        binding.recyclerLaps.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                // Newest split is at position 0, so "showing the newest" means scrolled to the top.
                followNewest = !rv.canScrollVertically(-1)
            }
        })

        binding.btnStartPause.setOnClickListener {
            viewModel.startOrPause()
            renderElapsed()
        }
        binding.btnReset.setOnClickListener {
            viewModel.reset()
            renderElapsed()
        }
        binding.btnLap.setOnClickListener { viewModel.lap() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.running.collect { running ->
                binding.btnStartPause.setImageResource(
                    if (running) R.drawable.ic_stopwatch_pause else R.drawable.ic_stopwatch_play
                )
                binding.btnStartPause.contentDescription =
                    getString(if (running) R.string.stopwatch_pause else R.string.stopwatch_start)
            }
        }

        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.laps.collect { renderLaps(it) }
        }
    }

    override fun onStart() {
        super.onStart()
        // Re-render immediately so returning to the tab never shows a stale figure for a frame.
        renderElapsed()
        renderLaps(viewModel.laps.value)
        binding.root.postDelayed(tick, TICK_MS)
    }

    override fun onStop() {
        super.onStop()
        _binding?.root?.removeCallbacks(tick)
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding?.root?.removeCallbacks(tick)
        _binding = null
    }

    /**
     * Show, size and scroll the split card.
     *
     * The card does not exist until the first split is taken — until then the dial is centred on
     * its own. Once it appears it grows with each split until it is as tall as the dial, and from
     * there stays fixed and scrolls internally.
     */
    private fun renderLaps(laps: List<org.snrkl.pebblealarm.stopwatch.Lap>) {
        val binding = _binding ?: return

        if (laps.isEmpty()) {
            binding.lapsCard.visibility = View.GONE
            followNewest = true
            return
        }

        val wasEmpty = binding.lapsCard.visibility != View.VISIBLE
        binding.lapsCard.visibility = View.VISIBLE
        lapAdapter.submitLaps(laps)
        binding.recyclerLaps.post {
            capCardHeightToDial()
            // A new split only pulls the view if the user is already reading the newest ones.
            if (followNewest) binding.recyclerLaps.scrollToPosition(0)
        }
        if (wasEmpty) followNewest = true
    }

    /**
     * Let the list grow naturally until the card matches the dial's height, then pin it.
     *
     * Measured against the dial rather than a fixed dp so it holds on any screen size, and applied
     * after layout because the row heights are not known until the RecyclerView has measured.
     */
    private fun capCardHeightToDial() {
        val binding = _binding ?: return
        binding.lapsCard.post {
            val b = _binding ?: return@post
            val dialHeight = b.ring.height
            if (dialHeight <= 0) return@post
            val params = b.recyclerLaps.layoutParams
            val naturalHeight = b.recyclerLaps.computeVerticalScrollRange()
            // Card chrome (header, rule, padding) sits above the list, so the list itself is
            // capped at the dial height minus that chrome.
            val chrome = b.lapsCard.height - b.recyclerLaps.height
            val maxList = (dialHeight - chrome).coerceAtLeast(0)
            val target = if (naturalHeight > maxList && maxList > 0) maxList
                         else ViewGroup.LayoutParams.WRAP_CONTENT
            if (params.height != target) {
                params.height = target
                b.recyclerLaps.layoutParams = params
            }
        }
    }

    private fun renderElapsed() {
        val binding = _binding ?: return
        val elapsed = viewModel.elapsedMs()
        binding.elapsedMajor.text = formatElapsedMajor(elapsed)
        binding.elapsedHundredths.text = formatElapsedHundredths(elapsed)
        // The dial sweeps once per minute.
        binding.ring.progress = (elapsed % 60_000L) / 60_000f
    }

    private companion object {
        const val TICK_MS = 33L
    }
}
