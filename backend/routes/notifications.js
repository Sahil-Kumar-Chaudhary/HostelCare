const express = require("express");
const mongoose = require("mongoose");
const Notification = require("../models/Notification");
const auth = require("../middleware/auth");
const { applyTenantFilter, resolveTenantId } = require("../utils/tenantUtils");

const router = express.Router();

const getNotificationsHandler = async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const listQuery = applyTenantFilter({ recipient: req.user.userId }, actorTenantId);
    const unreadQuery = applyTenantFilter({ recipient: req.user.userId, isRead: false }, actorTenantId);

    const notifications = await Notification.find(listQuery)
      .sort({ createdAt: -1 })
      .limit(50);
    const unreadCount = await Notification.countDocuments(unreadQuery);

    res.json({
      success: true,
      unreadCount,
      notifications: notifications.map((n) => ({
        id: n._id.toString(),
        title: n.title,
        message: n.message,
        type: n.type,
        complaintId: n.complaintId ? n.complaintId.toString() : null,
        isRead: Boolean(n.isRead),
        createdAt: n.createdAt
      }))
    });
  } catch (error) {
    console.error("Get notifications error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
};

const markAllNotificationsReadHandler = async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    await Notification.updateMany(
      applyTenantFilter({ recipient: req.user.userId, isRead: false }, actorTenantId),
      { $set: { isRead: true } }
    );

    res.json({
      success: true,
      message: "All notifications marked as read",
      unreadCount: 0
    });
  } catch (error) {
    console.error("Mark all notifications read error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
};

const markNotificationReadHandler = async (req, res) => {
  try {
    const actorTenantId = resolveTenantId(req.user && req.user.tenantId);
    const notificationId = req.params && req.params.id ? String(req.params.id).trim() : "";
    if (!mongoose.Types.ObjectId.isValid(notificationId)) {
      return res.status(400).json({ message: "Invalid notification ID" });
    }

    const notification = await Notification.findOne(
      applyTenantFilter({ _id: notificationId, recipient: req.user.userId }, actorTenantId)
    );

    if (!notification) {
      return res.status(404).json({ message: "Notification not found" });
    }

    if (!notification.isRead) {
      notification.isRead = true;
      await notification.save();
    }

    const unreadCount = await Notification.countDocuments(
      applyTenantFilter({ recipient: req.user.userId, isRead: false }, actorTenantId)
    );

    res.json({
      success: true,
      message: "Marked as read",
      notificationId: notification._id.toString(),
      isRead: true,
      unreadCount
    });
  } catch (error) {
    console.error("Mark notification read error:", error.message);
    res.status(500).json({ message: "Server error" });
  }
};

router.get("/", auth, getNotificationsHandler);
router.patch("/mark-all-read", auth, markAllNotificationsReadHandler);
router.patch("/:id/read", auth, markNotificationReadHandler);

router.getNotificationsHandler = getNotificationsHandler;
router.markNotificationReadHandler = markNotificationReadHandler;
router.markAllNotificationsReadHandler = markAllNotificationsReadHandler;

module.exports = router;
