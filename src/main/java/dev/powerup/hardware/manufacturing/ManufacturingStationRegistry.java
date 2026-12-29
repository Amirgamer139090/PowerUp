package dev.powerup.hardware.manufacturing;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;

public final class ManufacturingStationRegistry {
    private final TreeMap<String, ManufacturingStation> stations = new TreeMap<>();

    public void register(ManufacturingStation station) {
        Objects.requireNonNull(station, "station");
        ManufacturingStations.validate(station);
        if (stations.size() >= ManufacturingLimits.MAX_STATIONS && !stations.containsKey(station.id())) {
            throw new IllegalArgumentException("Manufacturing station registry is full");
        }
        if (stations.putIfAbsent(station.id(), station) != null) {
            throw new IllegalArgumentException("Duplicate manufacturing station: " + station.id());
        }
    }

    public Optional<ManufacturingStation> find(String id) {
        return Optional.ofNullable(stations.get(Objects.requireNonNull(id, "id")));
    }

    public List<ManufacturingStation> stations() {
        return List.copyOf(new ArrayList<>(stations.values()));
    }

    public int size() {
        return stations.size();
    }
}
