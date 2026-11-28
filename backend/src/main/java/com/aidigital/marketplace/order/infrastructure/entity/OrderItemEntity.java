package com.aidigital.marketplace.order.infrastructure.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

@TableName("order_item")
public class OrderItemEntity {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long orderId;
    private Long productId;
    private String productName;
    private Integer priceFen;
    private Integer quantity;
    private String deliveryType;
    private Integer nodeDurationDays;
    private Long nodeTrafficBytes;
    private Integer nodeDeviceLimit;
    private String nodeApiBaseUrl;
    private String nodeWebPath;
    private String nodeInboundIdsJson;
    private String nodeRegion;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getOrderId() {
        return orderId;
    }

    public void setOrderId(Long orderId) {
        this.orderId = orderId;
    }

    public Long getProductId() {
        return productId;
    }

    public void setProductId(Long productId) {
        this.productId = productId;
    }

    public String getProductName() {
        return productName;
    }

    public void setProductName(String productName) {
        this.productName = productName;
    }

    public Integer getPriceFen() {
        return priceFen;
    }

    public void setPriceFen(Integer priceFen) {
        this.priceFen = priceFen;
    }

    public Integer getQuantity() {
        return quantity;
    }

    public void setQuantity(Integer quantity) {
        this.quantity = quantity;
    }

    public String getDeliveryType() {
        return deliveryType;
    }

    public void setDeliveryType(String deliveryType) {
        this.deliveryType = deliveryType;
    }

    public Integer getNodeDurationDays() {
        return nodeDurationDays;
    }

    public void setNodeDurationDays(Integer nodeDurationDays) {
        this.nodeDurationDays = nodeDurationDays;
    }

    public Long getNodeTrafficBytes() {
        return nodeTrafficBytes;
    }

    public void setNodeTrafficBytes(Long nodeTrafficBytes) {
        this.nodeTrafficBytes = nodeTrafficBytes;
    }

    public Integer getNodeDeviceLimit() {
        return nodeDeviceLimit;
    }

    public void setNodeDeviceLimit(Integer nodeDeviceLimit) {
        this.nodeDeviceLimit = nodeDeviceLimit;
    }

    public String getNodeApiBaseUrl() {
        return nodeApiBaseUrl;
    }

    public void setNodeApiBaseUrl(String nodeApiBaseUrl) {
        this.nodeApiBaseUrl = nodeApiBaseUrl;
    }

    public String getNodeWebPath() {
        return nodeWebPath;
    }

    public void setNodeWebPath(String nodeWebPath) {
        this.nodeWebPath = nodeWebPath;
    }

    public String getNodeInboundIdsJson() {
        return nodeInboundIdsJson;
    }

    public void setNodeInboundIdsJson(String nodeInboundIdsJson) {
        this.nodeInboundIdsJson = nodeInboundIdsJson;
    }

    public String getNodeRegion() {
        return nodeRegion;
    }

    public void setNodeRegion(String nodeRegion) {
        this.nodeRegion = nodeRegion;
    }
}
