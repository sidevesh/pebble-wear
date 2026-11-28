package org.pebbleos.wear;
oneway interface IFirmwareEvents {
    void frame(long generation);
    void state(boolean ready, boolean parked, int pid, String error);
    void request(int kind, int value);
    void installed(boolean success);
}
