package io.kestra.plugin.nebius.instances;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.not;

class TriggerStateKeyTest {
    @Test
    void stateKeysOfDifferentFlowAndTriggerPairsDoNotCollide() {
        assertThat(Trigger.stateKey("a_b", "c", "p", "STOPPED"), not(Trigger.stateKey("a", "b_c", "p", "STOPPED")));
        assertThat(Trigger.stateKey("f", "t", "p", "STOPPED"), not(Trigger.stateKey("f", "t", "p", "RUNNING")));
    }
}
