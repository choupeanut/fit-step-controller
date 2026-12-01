package com.choupeanut.fitstepcontroller

import com.choupeanut.fitstepcontroller.domain.StepPlanner
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class WalkingPlanInputTest {
    private val planner = StepPlanner()

    @Test
    fun acceptsCommaDecimalStride() {
        val plan = parseWalkingPlan(planner, 5.0, "1000", " 0,8 ").getOrThrow()

        assertThat(plan.strideMeters).isEqualTo(0.8)
    }

    @Test
    fun rejectsUnparsableStrideInsteadOfFallingBackToDefault() {
        val failure = parseWalkingPlan(planner, 5.0, "1000", "abc").exceptionOrNull()

        assertThat(failure).hasMessageThat().startsWith("步幅")
    }

    @Test
    fun rejectsMissingTargetAndPlansOverTheFiveHourCap() {
        assertThat(parseWalkingPlan(planner, 5.0, "", "0.75").exceptionOrNull())
            .hasMessageThat().contains("目標步數")
        // 100,000 steps x 1.4 m at 3 km/h is about 47 hours.
        assertThat(parseWalkingPlan(planner, 3.0, "100000", "1.4").exceptionOrNull())
            .hasMessageThat().contains("5 小時")
    }
}
