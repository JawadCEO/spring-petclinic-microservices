'use strict';

angular.module('visits')
    .controller('VisitsController', ['$http', '$state', '$stateParams', '$filter', '$timeout', '$scope',
        function ($http, $state, $stateParams, $filter, $timeout, $scope) {
        var self = this;
        var petId = $stateParams.petId || 0;
        var url = "api/visit/owners/" + ($stateParams.ownerId || 0) + "/pets/" + petId + "/visits";
        self.date = new Date();
        self.desc = "";
        self.visitTypes = ["ROUTINE", "EMERGENCY", "URGENT_CARE"];
        self.visitType = "ROUTINE";
        self.degraded = false;
        var recheck = null;

        // The gateway's visits fallback marks its answer with this header (W12)
        function isDegraded(resp) {
            return resp && resp.headers && resp.headers('X-Petclinic-Degraded') === 'true';
        }

        // While degraded, the form is replaced by a banner; ask again every 10 seconds
        function load() {
            $http.get(url).then(function (resp) {
                self.visits = resp.data;
                self.degraded = false;
            }, function (resp) {
                if (isDegraded(resp)) {
                    self.degraded = true;
                    recheck = $timeout(load, 10000);
                }
            });
        }

        load();
        $scope.$on('$destroy', function () {
            $timeout.cancel(recheck);
        });

        self.submit = function () {
            var data = {
                date: $filter('date')(self.date, "yyyy-MM-dd"),
                description: self.desc,
                visitType: self.visitType
            };

            $http.post(url, data).then(function () {
                $state.go('ownerDetails', { ownerId: $stateParams.ownerId });
            }, function (resp) {
                if (isDegraded(resp)) {
                    self.degraded = true;
                    $timeout.cancel(recheck);
                    recheck = $timeout(load, 10000);
                }
            });
        };
    }]);
