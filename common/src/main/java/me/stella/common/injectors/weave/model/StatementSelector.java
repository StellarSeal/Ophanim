package me.stella.common.injectors.weave.model;

import me.stella.common.injectors.weave.annotation.values.StatementKind;

public record StatementSelector(
        StatementKind kind,
        InvocationSelector invocation,
        DeclarationSelector declaration,
        OpcodeSelector opcode
) {

    public static StatementSelector invocation(InvocationSelector invocation) {
        return new StatementSelector(StatementKind.INVOCATION, invocation, null, null);
    }

    public static StatementSelector declaration(DeclarationSelector declaration) {
        return new StatementSelector(StatementKind.DECLARATION, null, declaration, null);
    }

    public static StatementSelector opcode(OpcodeSelector opcode) {
        return new StatementSelector(StatementKind.OPCODE, null, null, opcode);
    }
}
