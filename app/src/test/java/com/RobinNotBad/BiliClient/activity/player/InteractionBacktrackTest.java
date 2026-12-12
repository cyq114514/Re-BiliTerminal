package com.RobinNotBad.BiliClient.activity.player;

import com.RobinNotBad.BiliClient.model.InteractionVideoData;
import com.RobinNotBad.BiliClient.model.InteractionVideoData.InteractionHiddenVar;
import com.RobinNotBad.BiliClient.model.InteractionVideoData.InteractionQuestion;

import org.junit.Test;

import java.util.ArrayList;

import static org.junit.Assert.*;

public class InteractionBacktrackTest {
    private static InteractionVideoData node(long edge, long keys) {
        InteractionVideoData data = new InteractionVideoData();
        data.edgeId = edge;
        data.hiddenVars = new ArrayList<>();
        InteractionHiddenVar var = new InteractionHiddenVar();
        var.idV2 = "keys";
        var.value = keys;
        data.hiddenVars.add(var);
        return data;
    }

    private static InteractionQuestion question() {
        InteractionQuestion question = new InteractionQuestion();
        question.type = 1;
        return question;
    }

    @Test
    public void rewindingRestoresIndependentPreChoiceVariablesAndExactNode() {
        InteractionVideoData source = node(7, 0);
        InteractionQuestion question = question();
        InteractionBacktrack.Checkpoint choice =
                InteractionBacktrack.capture(1, 20, 3, 12500, source, question);

        source.hiddenVars.get(0).value = 9;
        InteractionVideoData restored = choice.restore();
        assertEquals(7L, restored.edgeId);
        assertEquals(20L, choice.cid);
        assertEquals(12500L, choice.positionMs);
        assertSame(question, choice.question);
        assertEquals(0L, restored.hiddenVars.get(0).value);
        restored.hiddenVars.get(0).value = 2;
        assertEquals(0L, choice.restore().hiddenVars.get(0).value);
    }

    @Test
    public void successfulManualChoiceReplacesPreviousButAutoJumpDoesNot() {
        InteractionBacktrack state = new InteractionBacktrack();
        InteractionVideoData first = node(7, 0);
        InteractionVideoData second = node(8, 1);
        InteractionVideoData third = node(9, 1);
        InteractionBacktrack.Checkpoint firstChoice =
                InteractionBacktrack.capture(1, 20, 3, 100, first, question());
        InteractionBacktrack.Checkpoint secondChoice =
                InteractionBacktrack.capture(1, 21, 3, 200, second, question());
        state.record(firstChoice, second);
        state.record(null, third);
        assertSame(firstChoice, state.available(1, 3, third));
        state.record(secondChoice, third);
        assertSame(secondChoice, state.available(1, 3, third));
        state.consume(firstChoice);
        assertSame(secondChoice, state.available(1, 3, third));
        state.consume(secondChoice);
        assertNull(state.available(1, 3, second));
    }

    @Test
    public void authorRestrictionAndDifferentVideoOrGraphBlockRestoration() {
        InteractionBacktrack state = new InteractionBacktrack();
        InteractionVideoData allowed = node(7, 0);
        InteractionVideoData blocked = node(8, 1);
        blocked.noBacktracking = 1;
        assertNull(InteractionBacktrack.capture(1, 20, 3, 0, blocked, question()));
        assertNull(InteractionBacktrack.capture(1, 20, 3, 0, allowed, new InteractionQuestion()));
        InteractionBacktrack.Checkpoint choice =
                InteractionBacktrack.capture(1, 20, 3, 0, allowed, question());
        state.record(choice, allowed);
        assertNull(state.available(2, 3, allowed));
        assertNull(state.available(1, 4, allowed));
        assertNull(state.available(1, 3, blocked));
        state.record(null, blocked);
        assertNull(state.available(1, 3, allowed));
    }
}
