package com.aidigital.marketplace.node.application;

import java.net.InetAddress;
import java.net.UnknownHostException;

@FunctionalInterface
public interface ControlPlaneDnsResolver {

    InetAddress[] resolve(String host) throws UnknownHostException;
}
