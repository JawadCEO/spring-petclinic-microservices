'use strict';

/**
 * Bell in the menu bar with the number of alerts not yet seen, a list of the latest 20, and a toast
 * per alert. An emergency booking stands out; a cancellation never does, whatever its severity,
 * because the event type says what happened.
 */
angular.module('notifications')
    .component('notificationBell', {
        templateUrl: 'scripts/notifications/notification-bell.template.html',
        controller: ['$http', '$timeout', '$scope', 'AlertStream', function ($http, $timeout, $scope, AlertStream) {
            var self = this;
            var petNames = {};
            self.unread = 0;
            self.alerts = [];
            self.toasts = [];
            self.open = false;

            function petName(item) {
                if (petNames[item.petId]) {
                    item.petName = petNames[item.petId];
                    return;
                }
                item.petName = 'Pet ' + item.petId;
                $http.get('api/customer/owners/' + item.ownerId + '/pets/' + item.petId).then(function (resp) {
                    if (resp.data && resp.data.name) {
                        petNames[item.petId] = resp.data.name;
                        item.petName = resp.data.name;
                    }
                }, function () {
                    // keep "Pet <id>"
                });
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
                var item = angular.extend({}, alert);
                item.cancelled = alert.eventType === 'VISIT_CANCELLED';
                item.urgent = !item.cancelled && alert.severity === 'EMERGENCY';
                item.title = item.cancelled ? 'Visit cancelled' : (item.urgent ? 'Emergency visit booked' : 'Visit booked');
                petName(item);
                self.alerts.unshift(item);
                self.alerts = self.alerts.slice(0, 20);
                if (!self.open) {
                    self.unread++;
                }
                self.toasts.push(item);
                $timeout(function () {
                    self.dismiss(item);
                }, item.urgent ? 15000 : 6000);
            };

            $scope.$on('$destroy', AlertStream.subscribe(self.onAlert));
        }]
    });
