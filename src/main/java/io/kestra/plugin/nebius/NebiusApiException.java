package io.kestra.plugin.nebius;

import io.grpc.Status;
import lombok.Getter;

/** A failed Nebius API call or operation, carrying the gRPC status code. */
@Getter
public class NebiusApiException extends RuntimeException {
    private final Status.Code code;

    public NebiusApiException(Status.Code code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public boolean isNotFound() {
        return code == Status.Code.NOT_FOUND;
    }
}
