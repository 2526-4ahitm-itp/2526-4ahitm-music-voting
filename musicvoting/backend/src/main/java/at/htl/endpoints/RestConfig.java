package at.htl.endpoints;

import jakarta.ws.rs.ApplicationPath;
import jakarta.ws.rs.core.Application;

/** Serves every REST endpoint under {@code /api}. */
@ApplicationPath("api")
public class RestConfig extends Application {
}
