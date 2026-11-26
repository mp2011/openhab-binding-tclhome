package org.openhab.binding.tclhome.internal.api;

import java.time.Duration;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

/** Runs the AWS SigV4 "get-vanilla" test vector. */
public class SigV4Check {
    public static void main(String[] args) {
        ZonedDateTime t = ZonedDateTime.of(2015, 8, 30, 12, 36, 0, 0, ZoneOffset.UTC);
        var req = AwsSigV4.build("GET", "example.amazonaws.com", List.of(), "", new byte[0], "us-east-1", "service",
                "AKIDEXAMPLE", "wJalrXUtnFEMI/K7MDENG+bPxRfiCYEXAMPLEKEY", null, Duration.ofSeconds(5), t);
        String auth = req.headers().firstValue("Authorization").orElse("");
        String expected = "5fa00fa31553b73ebf1942676e86291e8372ff2a2260956d9b8aae1d763fbf31";
        System.out.println(auth);
        System.out.println(auth.endsWith("Signature=" + expected) ? "SIGV4 OK" : "SIGV4 MISMATCH");
        var pub = AwsSigV4.build("POST", "data-ats.iot.eu-central-1.amazonaws.com",
                List.of("topics", "$aws/things/abc/shadow/update"), "qos=1", "{}".getBytes(), "eu-central-1",
                "iotdata", "AK", "SK", "TOKEN", Duration.ofSeconds(5), t);
        System.out.println(pub.uri());
        System.out.println("MD5 " + TclCloudApi.md5Hex("password"));
    }
}
