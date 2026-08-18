package bdd;

import controlplane.process.bgp.ISP;

/** Describes the network meaning of a variable in Expresso's shared prefix/environment BDD. */
public final class BddVariableDescriptor {
  public enum Kind {
    PREFIX_IP,
    PREFIX_LENGTH,
    ISP_CONTROL_PLANE,
    ISP_DATA_PLANE
  }

  private final Kind kind;
  private final Integer bit;
  private final String isp;
  private final Long asn;
  private final String ip;
  private final Integer prefixLength;

  private BddVariableDescriptor(
      Kind kind, Integer bit, ISP isp, Integer prefixLength) {
    this.kind = kind;
    this.bit = bit;
    this.isp = isp == null ? null : isp.getName();
    this.asn = isp == null ? null : isp.getAs();
    this.ip = isp == null ? null : isp.getIp().toString();
    this.prefixLength = prefixLength;
  }

  public static BddVariableDescriptor prefixIp(int bit) {
    return new BddVariableDescriptor(Kind.PREFIX_IP, bit, null, null);
  }

  public static BddVariableDescriptor prefixLength(int bit) {
    return new BddVariableDescriptor(Kind.PREFIX_LENGTH, bit, null, null);
  }

  public static BddVariableDescriptor ispControlPlane(ISP isp) {
    return new BddVariableDescriptor(Kind.ISP_CONTROL_PLANE, null, isp, null);
  }

  public static BddVariableDescriptor ispDataPlane(ISP isp, int prefixLength) {
    return new BddVariableDescriptor(Kind.ISP_DATA_PLANE, null, isp, prefixLength);
  }

  public Kind getKind() {
    return kind;
  }

  public Integer getBit() {
    return bit;
  }

  public String getIsp() {
    return isp;
  }

  public Long getAsn() {
    return asn;
  }

  public String getIp() {
    return ip;
  }

  public Integer getPrefixLength() {
    return prefixLength;
  }
}
