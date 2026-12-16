package io.github.nanoforged.sdg.internal;

import org.gradle.api.attributes.AttributeDisambiguationRule;
import org.gradle.api.attributes.Bundling;
import org.gradle.api.attributes.MultipleCandidatesDetails;

/** Prefer plain classpath artifacts when both exist; standalone bundles remain usable. */
public abstract class ToolBundlingDisambiguation implements AttributeDisambiguationRule<Bundling> {
    @Override public void execute(MultipleCandidatesDetails<Bundling> details) {
        if (details.getConsumerValue() == null) {
            details.getCandidateValues().stream().filter(value -> value.getName().equals(Bundling.EXTERNAL))
                    .findFirst().ifPresent(details::closestMatch);
        }
    }
}
