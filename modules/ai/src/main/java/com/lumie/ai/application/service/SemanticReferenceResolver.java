package com.lumie.ai.application.service;

import com.lumie.ai.application.dto.request.SemanticQuery.Target;
import com.lumie.ai.application.dto.response.SemanticConversationState;
import com.lumie.ai.application.dto.response.SemanticConversationState.*;
import com.lumie.ai.application.dto.response.SemanticExecution.*;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.stereotype.Component;

/** Resolves structured mentions; never classifies words, substitutes metrics or grants authority. */
@Component
public final class SemanticReferenceResolver {
    public record Matches(List<Resource> resources,boolean complete) {
        public Matches { resources=List.copyOf(resources); }
    }
    public record Resolved(List<Resource> resources,Material unresolved) {
        public Resolved { resources=List.copyOf(resources); }
    }
    public Resolved resolve(Target mention,PendingSlot slot,Kind kind,boolean group,SemanticConversationState state,
            Function<String,Matches> lookup,Function<Resource,Optional<Resource>> refresh) {
        var selected=state.selectedRefs().stream().filter(binding -> binding.slot().equals(slot)).map(Binding::resource).toList();
        if (!selected.isEmpty()) return refresh(selected,slot,kind,group,refresh);
        if (mention==null) return pending(Material.missing(slot));
        if (mention.fromContext()) {
            var relevant=state.referenceTask().bindings().stream().filter(binding -> binding.resource().kind()==kind).toList();
            if (group && relevant.stream().map(binding -> binding.slot().taskIndex()).distinct().count()>1) return pending(Material.missing(slot));
            var references=new java.util.LinkedHashMap<Long,Resource>();
            relevant.stream().map(Binding::resource).forEach(ref -> references.putIfAbsent(ref.id(),ref));
            if (references.isEmpty()) return pending(Material.missing(slot));
            return refresh(List.copyOf(references.values()),slot,kind,group,refresh);
        }
        var found=lookup.apply(mention.name());
        if (!found.complete() || found.resources().size()>20) return pending(Material.limited(slot));
        if (found.resources().isEmpty()) return pending(Material.notFound(slot));
        if (found.resources().stream().anyMatch(ref -> ref.kind()!=kind)) return pending(Material.limited(slot));
        return found.resources().size()==1 ? new Resolved(found.resources(),null) : selection(slot,found.resources());
    }
    private Resolved refresh(List<Resource> resources,PendingSlot slot,Kind kind,boolean group,Function<Resource,Optional<Resource>> refresh) {
        var verified=new java.util.LinkedHashMap<Long,Resource>();
        for (var original:resources) {
            if (original.kind()!=kind) return pending(Material.limited(slot));
            var current=refresh.apply(original);
            if (current.isEmpty() || current.get().kind()!=kind || current.get().id()!=original.id()) return pending(Material.limited(slot));
            verified.putIfAbsent(current.get().id(),current.get());
        }
        var values=List.copyOf(verified.values());
        if (group || values.size()==1) return new Resolved(values,null);
        return values.size()>20 ? pending(Material.limited(slot)) : selection(slot,values);
    }
    private Resolved selection(PendingSlot slot,List<Resource> values) {
        return pending(Material.selection(slot,values.stream().map(ref -> new Choice(UUID.randomUUID().toString(),ref)).toList()));
    }
    private Resolved pending(Material material) { return new Resolved(List.of(),material); }
}
