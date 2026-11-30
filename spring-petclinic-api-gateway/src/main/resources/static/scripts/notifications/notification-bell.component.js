'use strict';

/**
 * Bell in the menu bar with the number of alerts not yet seen, a list of the latest 20, and a toast
 * per alert. An emergency booking stands out; a cancellation never does, whatever its severity,
 * because the event type says what happened.
 * On every (re)connection the latest records are read from the audit trail, so a reload or a dropped
 * connection loses nothing.
 */
angular.module('notifications')
    .component('notificationBell', {
        templateUrl: 'scripts/notifications/notification-bell.template.html',
        controller: ['$http', '$q', '$timeout', '$scope', 'AlertStream', function ($http, $q, $timeout, $scope, AlertStream) {
            var self = this;
            var owners = {};
            var loadedOnce = false;
            self.unread = 0;
            self.alerts = [];
            self.toasts = [];
            self.open = false;

            // Pet names come from the owner page's endpoint: one call per owner, cached, and outside
            // the per-client rate limit, so alerts cannot use up the bucket that ordinary pages need
            function petName(item) {
                item.petName = 'Pet ' + item.petId;
                if (!owners[item.ownerId]) {
                    owners[item.ownerId] = $http.get('api/gateway/owners/' + item.ownerId).then(function (resp) {
                        return resp.data;
                    }, function () {
                        delete owners[item.ownerId];
                        return $q.reject();
                    });
                }
                owners[item.ownerId].then(function (owner) {
                    (owner.pets || []).forEach(function (pet) {
                        if (pet.id === item.petId) {
                            item.petName = pet.name;
                        }
                    });
                });
            }

            function decorate(alert) {
                var item = angular.extend({}, alert);
                item.cancelled = alert.eventType === 'VISIT_CANCELLED';
                item.urgent = !item.cancelled && alert.severity === 'EMERGENCY';
                item.title = item.cancelled ? 'Visit cancelled' : (item.urgent ? 'Emergency visit booked' : 'Visit booked');
                petName(item);
                return item;
            }

            function known(eventId) {
                return self.alerts.some(function (a) {
                    return a.eventId === eventId;
                });
            }

            function keepLatest() {
                self.alerts.sort(function (a, b) {
                    return a.occurredAt < b.occurredAt ? 1 : -1;
                });
                self.alerts = self.alerts.slice(0, 20);
            }

            self.dismiss = function (toast) {
                self.toasts = self.toasts.filter(function (t) {
                    return t !== toast;
                });
            };

            self.toggle = function () {
                self.open = !self.open;
                if (self.open) {
                    self.unread = 0;
                }
            };

            self.onAlert = function (alert) {
                if (known(alert.eventId)) {
                    return;
                }
                var item = decorate(alert);
                self.alerts.unshift(item);
                keepLatest();
                if (!self.open) {
                    self.unread++;
                }
                self.toasts.push(item);
                $timeout(function () {
                    self.dismiss(item);
                }, item.urgent ? 15000 : 6000);
            };

            // First connection: fill the list from the audit trail. Later ones: add what arrived while
            // the connection was down and count it as unread, without a toast for each.
            self.onConnected = function () {
                $http.get('api/alert/audit?limit=20').then(function (resp) {
                    (resp.data || []).forEach(function (record) {
                        if (!known(record.eventId)) {
                            self.alerts.push(decorate(record));
                            if (loadedOnce && !self.open) {
                                self.unread++;
                            }
                        }
                    });
                    keepLatest();
                    loadedOnce = true;
                });
            };

            $scope.$on('$destroy', AlertStream.subscribe(self.onAlert, self.onConnected));
        }]
    });
