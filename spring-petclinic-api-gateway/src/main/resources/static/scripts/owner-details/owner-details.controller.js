'use strict';

angular.module('ownerDetails')
    .controller('OwnerDetailsController', ['$http', '$stateParams', function ($http, $stateParams) {
        var self = this;

        $http.get('api/gateway/owners/' + $stateParams.ownerId).then(function (resp) {
            self.owner = resp.data;
            // set by the gateway when it could not get the visits (W12)
            self.visitsDegraded = resp.headers('X-Petclinic-Degraded') === 'true';
        });

        self.cancelVisit = function (pet, visit) {
            var url = 'api/visit/owners/' + self.owner.id + '/pets/' + pet.id + '/visits/' + visit.id + '/cancel';
            visit.cancelError = null;
            $http.put(url).then(function (resp) {
                visit.status = resp.data.status;
            }, function (resp) {
                if (resp.status === 409) {
                    // cancelled elsewhere, for example in another tab
                    visit.status = 'CANCELLED';
                } else {
                    visit.cancelError = 'Could not cancel this visit. Please try again.';
                }
            });
        };
    }]);
