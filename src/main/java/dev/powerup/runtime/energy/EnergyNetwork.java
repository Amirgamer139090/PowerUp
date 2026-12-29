package dev.powerup.runtime.energy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

public final class EnergyNetwork {
    private final List<EnergyNetworkNode> nodes;
    private final List<EnergyNetworkLink> links;
    private final Map<String, EnergyNetworkNode> nodesById;
    private final Map<String, List<EnergyNetworkLink>> outgoing;
    private final List<EnergyNetworkNode> processingOrder;
    private long tickCounter;

    public EnergyNetwork(Collection<EnergyNetworkNode> nodes, Collection<EnergyNetworkLink> links) {
        Objects.requireNonNull(nodes, "nodes");
        Objects.requireNonNull(links, "links");
        if (nodes.size() > EnergyConstants.MAX_ENERGY_NETWORK_NODES
                || links.size() > EnergyConstants.MAX_ENERGY_NETWORK_LINKS) {
            throw new IllegalArgumentException("Energy network exceeds its node or link limit");
        }
        TreeMap<String, EnergyNetworkNode> nodeMap = new TreeMap<>();
        for (EnergyNetworkNode node : nodes) {
            Objects.requireNonNull(node, "node");
            if (nodeMap.putIfAbsent(node.id(), node) != null) {
                throw new IllegalArgumentException("Duplicate energy network node ID: " + node.id());
            }
        }
        this.nodes = List.copyOf(nodeMap.values());
        this.nodesById = Map.copyOf(nodeMap);
        TreeMap<String, EnergyNetworkLink> linkMap = new TreeMap<>();
        Set<String> directedPairs = new HashSet<>();
        for (EnergyNetworkLink link : links) {
            Objects.requireNonNull(link, "link");
            EnergyNetworkNode source = requireNode(link.source());
            EnergyNetworkNode destination = requireNode(link.destination());
            if (!source.compatibleWith(destination)) {
                throw new IllegalArgumentException("Incompatible voltage tiers on link " + link.id());
            }
            if (!directedPairs.add(link.source() + "\u0000" + link.destination())) {
                throw new IllegalArgumentException("Duplicate directed energy link: " + link.id());
            }
            if (linkMap.putIfAbsent(link.id(), link) != null) {
                throw new IllegalArgumentException("Duplicate energy network link ID: " + link.id());
            }
        }
        this.links = List.copyOf(linkMap.values());
        this.outgoing = buildOutgoing(this.links);
        this.processingOrder = computeProcessingOrder();
    }

    public EnergyNetworkResult tick() {
        return tick(tickCounter);
    }

    public EnergyNetworkResult tick(long tick) {
        if (tick < 0) {
            throw new IllegalArgumentException("Network tick must be non-negative");
        }
        this.tickCounter = tick;
        if (nodes.isEmpty()) {
            return new EnergyNetworkResult(List.of(), 0, 0, 0, 0, false, EnergyNetworkResult.State.OFFLINE);
        }
        for (EnergyNetworkNode node : nodes) {
            node.resetTick();
        }
        long generated = 0;
        for (EnergyNetworkNode node : nodes) {
            generated += node.generate();
        }
        List<EnergyNetworkResult.Transfer> transfers = new ArrayList<>();
        long transferred = 0;
        transferLoop:
        for (EnergyNetworkNode source : processingOrder) {
            List<EnergyNetworkLink> sourceLinks = outgoing.get(source.id());
            if (sourceLinks.isEmpty()) {
                continue;
            }
            int offset = (int) Math.floorMod(tickCounter, sourceLinks.size());
            for (int index = 0; index < sourceLinks.size(); index++) {
                if (transfers.size() >= EnergyConstants.MAX_ENERGY_NETWORK_TRANSFERS_PER_TICK) {
                    break transferLoop;
                }
                EnergyNetworkLink link = sourceLinks.get((offset + index) % sourceLinks.size());
                transferred += transfer(link, transfers);
            }
        }
        tickCounter = tickCounter == Long.MAX_VALUE ? 0 : tickCounter + 1;
        long consumed = 0;
        for (EnergyNetworkNode node : nodes) {
            consumed += node.consume();
        }
        boolean overloaded = nodes.stream().anyMatch(EnergyNetworkNode::overloaded);
        int partitions = countPartitions();
        boolean active = generated + transferred + consumed > 0
                || nodes.stream().anyMatch(node -> node.store().getStored() > 0);
        EnergyNetworkResult.State state = overloaded ? EnergyNetworkResult.State.OVERLOADED
                : active ? EnergyNetworkResult.State.ACTIVE : EnergyNetworkResult.State.IDLE;
        return new EnergyNetworkResult(List.copyOf(transfers), generated, consumed, transferred, partitions,
                overloaded, state);
    }

    public Optional<EnergyNetworkNode> node(String id) {
        return Optional.ofNullable(nodesById.get(id));
    }

    public List<EnergyNetworkNode> nodes() {
        return nodes;
    }

    public List<EnergyNetworkLink> links() {
        return links;
    }

    public Map<String, Long> snapshot() {
        TreeMap<String, Long> result = new TreeMap<>();
        for (EnergyNetworkNode node : nodes) {
            result.put(node.id(), node.store().getStored());
        }
        return Collections.unmodifiableMap(result);
    }

    public long totalStored() {
        long total = 0;
        for (EnergyNetworkNode node : nodes) {
            total += node.store().getStored();
        }
        return total;
    }

    private long transfer(EnergyNetworkLink link, List<EnergyNetworkResult.Transfer> transfers) {
        EnergyNetworkNode source = requireNode(link.source());
        EnergyNetworkNode destination = requireNode(link.destination());
        if (!source.canSource() || !destination.canSink() || !source.compatibleWith(destination)) {
            return 0;
        }
        long amount = Math.min(link.maxTransfer(), Math.min(source.outputRemaining(), destination.inputRemaining()));
        amount = Math.min(amount, source.store().getStored());
        amount = Math.min(amount, destination.store().getCapacity() - destination.store().getStored());
        if (amount <= 0) {
            if (source.store().getStored() > 0 && destination.store().isFull()) {
                source.markOverloaded();
                destination.markOverloaded();
            }
            return 0;
        }
        long moved = source.store().transferTo(destination.store(), amount);
        if (moved <= 0) {
            return 0;
        }
        source.outputRemaining(source.outputRemaining() - moved);
        destination.inputRemaining(destination.inputRemaining() - moved);
        source.recordTransferOut(moved);
        destination.recordTransferIn(moved);
        transfers.add(new EnergyNetworkResult.Transfer(link.id(), source.id(), destination.id(), moved));
        return moved;
    }

    private EnergyNetworkNode requireNode(String id) {
        EnergyNetworkNode node = nodesById.get(id);
        if (node == null) {
            throw new IllegalArgumentException("Unknown energy network node: " + id);
        }
        return node;
    }

    private Map<String, List<EnergyNetworkLink>> buildOutgoing(List<EnergyNetworkLink> links) {
        Map<String, List<EnergyNetworkLink>> result = new HashMap<>();
        for (EnergyNetworkNode node : nodes) {
            result.put(node.id(), new ArrayList<>());
        }
        for (EnergyNetworkLink link : links) {
            result.get(link.source()).add(link);
        }
        for (Map.Entry<String, List<EnergyNetworkLink>> entry : result.entrySet()) {
            entry.setValue(List.copyOf(entry.getValue()));
        }
        return result;
    }

    private List<EnergyNetworkNode> computeProcessingOrder() {
        Map<String, Integer> indegree = new HashMap<>();
        Map<String, List<String>> destinations = new HashMap<>();
        for (EnergyNetworkNode node : nodes) {
            indegree.put(node.id(), 0);
            destinations.put(node.id(), new ArrayList<>());
        }
        for (EnergyNetworkLink link : links) {
            indegree.compute(link.destination(), (id, value) -> value + 1);
            destinations.get(link.source()).add(link.destination());
        }
        TreeSet<String> ready = new TreeSet<>();
        for (EnergyNetworkNode node : nodes) {
            if (indegree.get(node.id()) == 0) {
                ready.add(node.id());
            }
        }
        List<EnergyNetworkNode> order = new ArrayList<>(nodes.size());
        while (!ready.isEmpty()) {
            String id = ready.first();
            ready.remove(id);
            order.add(requireNode(id));
            for (String destination : destinations.get(id)) {
                int remaining = indegree.computeIfPresent(destination, (key, value) -> value - 1);
                if (remaining == 0) {
                    ready.add(destination);
                }
            }
        }
        if (order.size() != nodes.size()) {
            throw new IllegalArgumentException("Energy network links must be acyclic");
        }
        return List.copyOf(order);
    }

    private int countPartitions() {
        Map<String, List<String>> adjacency = new HashMap<>();
        for (EnergyNetworkNode node : nodes) {
            adjacency.put(node.id(), new ArrayList<>());
        }
        for (EnergyNetworkLink link : links) {
            adjacency.get(link.source()).add(link.destination());
            adjacency.get(link.destination()).add(link.source());
        }
        Set<String> visited = new HashSet<>();
        int partitions = 0;
        for (EnergyNetworkNode node : nodes) {
            if (!visited.add(node.id())) {
                continue;
            }
            partitions++;
            ArrayDeque<String> pending = new ArrayDeque<>();
            pending.add(node.id());
            while (!pending.isEmpty()) {
                String current = pending.removeFirst();
                for (String adjacent : adjacency.get(current)) {
                    if (visited.add(adjacent)) {
                        pending.addLast(adjacent);
                    }
                }
            }
        }
        return partitions;
    }
}
