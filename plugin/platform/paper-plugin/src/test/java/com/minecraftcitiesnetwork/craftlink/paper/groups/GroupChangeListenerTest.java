package com.minecraftcitiesnetwork.craftlink.paper.groups;

import java.lang.reflect.Proxy;
import java.util.Set;
import net.luckperms.api.node.Node;
import net.luckperms.api.node.types.InheritanceNode;
import net.luckperms.api.node.types.PermissionNode;
import org.jetbrains.annotations.NotNull;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

class GroupChangeListenerTest {

    private static final Node VIP = node(InheritanceNode.class);
    private static final Node STAFF = node(InheritanceNode.class);
    private static final Node FLY = node(PermissionNode.class);

    @Test
    void aNewGroupIsAChange() {
        Assertions.assertTrue(GroupChangeListener.groupsChanged(Set.of(FLY), Set.of(FLY, VIP)));
    }

    @Test
    void aRemovedGroupIsAChange() {
        Assertions.assertTrue(GroupChangeListener.groupsChanged(Set.of(VIP, STAFF), Set.of(VIP)));
    }

    @Test
    void aPermissionChangeAloneIsNotAGroupChange() {
        Assertions.assertFalse(GroupChangeListener.groupsChanged(Set.of(VIP), Set.of(VIP, FLY)));
    }

    // Real nodes need a running LuckPerms; a proxy of the node's interface is enough for its type.
    private static @NotNull Node node(@NotNull Class<? extends Node> type) {
        return (Node) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) ->
                switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> type.getSimpleName();
                    default -> throw new UnsupportedOperationException(method.getName());
                });
    }
}
