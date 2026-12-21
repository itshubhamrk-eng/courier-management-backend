package com.courier.modules.ewaybill.application.provider;

/**
 * Stands in for a GSP account whose login was refused: answers every call without making it,
 * so a wrong password is not tried again and again (which can lock the account). Saving the
 * account lifts it.
 */
public class BlockedEwayBillProvider implements EwayBillProvider {

    private final String message;

    public BlockedEwayBillProvider(String reason) {
        this.message = "The E-Way Bill account's login was refused (" + (reason == null ? "no reason given" : reason)
                + "). An administrator must correct it in Settings.";
    }

    @Override
    public PartAResult generatePartA(PartARequest request) {
        return PartAResult.accountRefused(null, message);
    }

    @Override
    public PartBResult updatePartB(PartBRequest request) {
        return PartBResult.accountRefused(message);
    }

    @Override
    public StatusResult getStatus(String ewayBillNumber) {
        return StatusResult.failure(FailureKind.ACCOUNT, message);
    }

    @Override
    public CancelResult cancel(CancelRequest request) {
        return CancelResult.of(FailureKind.ACCOUNT, message, null);
    }

    @Override
    public LookupResult findByDocument(LookupRequest request) {
        return LookupResult.failure(FailureKind.ACCOUNT, message);
    }

    @Override
    public VehicleLookupResult findVehicle(String ewayBillNumber, String vehicleNumber) {
        return VehicleLookupResult.failure(FailureKind.ACCOUNT, message);
    }

    @Override
    public ExtendResult extend(ExtendRequest request) {
        return ExtendResult.failure(FailureKind.ACCOUNT, message);
    }
}
