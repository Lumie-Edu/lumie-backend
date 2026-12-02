package com.lumie.ai.application.port.out;

import com.lumie.ai.application.dto.request.SemanticTurnRequests.IdentityKind;
import com.lumie.ai.application.dto.response.SemanticExecution.AccessScope;
import java.util.List;

/** Identity evidence only; no canonical references, numeric results or selection authority. */
public interface IdentityNameLookupPort {
    record NameMatches(List<String> names,boolean complete) {
        public NameMatches { names=List.copyOf(names); }
        public static NameMatches incomplete() { return new NameMatches(List.of(),false); }
    }
    NameMatches lookup(IdentityKind kind,String text,AccessScope current);
}
