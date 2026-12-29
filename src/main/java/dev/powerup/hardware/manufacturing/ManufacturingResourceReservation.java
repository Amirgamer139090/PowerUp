package dev.powerup.hardware.manufacturing;

public interface ManufacturingResourceReservation {
    boolean commit();

    boolean rollback();

    ManufacturingResourceState state();
}
