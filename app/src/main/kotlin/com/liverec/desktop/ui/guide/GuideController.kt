package com.liverec.desktop.ui.guide

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * 交互引导状态机（纯状态控制，便于独立单测）。
 */
@Stable
class GuideController(
    private val onNavigate: (GuideDestination) -> Unit,
    private val onOverviewDismissed: () -> Unit,
    private val onTourCompleted: (GuideTourId) -> Unit,
    private val onOpenHubAfterFinish: () -> Unit = {},
    private val onTourEnded: (GuideTourId) -> Unit = {},
) {
    var activeTour by mutableStateOf<GuideTour?>(null)
        private set

    var stepIndex by mutableIntStateOf(0)
        private set

    var stepDirection by mutableIntStateOf(1)
        private set

    var startSource by mutableStateOf(GuideStartSource.SETTINGS_HUB)
        private set

    val currentStep: GuideStep?
        get() = activeTour?.steps?.getOrNull(stepIndex)

    val isActive: Boolean
        get() = activeTour != null

    val isFirstStep: Boolean
        get() = stepIndex <= 0

    val isLastStep: Boolean
        get() = activeTour?.let { stepIndex >= it.steps.lastIndex } ?: false

    fun start(tourId: GuideTourId, source: GuideStartSource) {
        val tour = GuideCatalog.tourById(tourId)
        if (tour.steps.isEmpty()) return
        startSource = source
        stepDirection = 1
        stepIndex = 0
        activeTour = tour
        onNavigate(tour.steps.first().destination)
    }

    fun next() {
        val tour = activeTour ?: return
        if (isLastStep) {
            finish(returnToHub = false)
            return
        }
        val nextIndex = stepIndex + 1
        val nextStep = tour.steps.getOrNull(nextIndex) ?: return
        stepDirection = 1
        stepIndex = nextIndex
        onNavigate(nextStep.destination)
    }

    fun previous() {
        val tour = activeTour ?: return
        if (isFirstStep) return
        val prevIndex = stepIndex - 1
        val prevStep = tour.steps.getOrNull(prevIndex) ?: return
        stepDirection = -1
        stepIndex = prevIndex
        onNavigate(prevStep.destination)
    }

    fun jumpToStep(targetIndex: Int) {
        val tour = activeTour ?: return
        if (targetIndex !in tour.steps.indices || targetIndex == stepIndex) return
        stepDirection = if (targetIndex > stepIndex) 1 else -1
        stepIndex = targetIndex
        onNavigate(tour.steps[targetIndex].destination)
    }

    fun dismiss() {
        val tour = activeTour ?: return
        if (tour.isAutoOverview) {
            onOverviewDismissed()
        }
        activeTour = null
        onTourEnded(tour.id)
    }

    fun finish(returnToHub: Boolean = false) {
        val tour = activeTour ?: return
        if (tour.isAutoOverview) {
            onOverviewDismissed()
        }
        onTourCompleted(tour.id)
        activeTour = null
        onTourEnded(tour.id)
        if (returnToHub) {
            onOpenHubAfterFinish()
        }
    }
}
