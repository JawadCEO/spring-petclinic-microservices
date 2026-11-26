'use strict';

/**
 * Live visit alerts from notification-alert-service: a STOMP subscription to /topic/notifications
 * over the gateway's /ws route. Small enough to need no client library. Reconnects after 5 seconds
 * when the connection drops, for example while the alert service restarts.
 */
angular.module('notifications')
    .factory('AlertStream', ['$rootScope', '$timeout', function ($rootScope, $timeout) {
        var listeners = [];
        var socket = null;
        var buffer = '';

        function url() {
            return (location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/ws';
        }

        function send(ws, command, headers) {
            var frame = command + '\n';
            Object.keys(headers).forEach(function (name) {
                frame += name + ':' + headers[name] + '\n';
            });
            ws.send(frame + '\n\u0000');
        }

        // STOMP frames end with a NUL byte; one WebSocket message can hold part of a frame or several
        function frames(chunk) {
            var complete = [];
            var end;
            buffer += chunk;
            while ((end = buffer.indexOf('\u0000')) >= 0) {
                var frame = buffer.slice(0, end).replace(/^[\r\n]+/, '');
                buffer = buffer.slice(end + 1);
                if (frame) {
                    complete.push(frame);
                }
            }
            return complete;
        }

        function parse(frame) {
            var split = frame.indexOf('\n\n');
            return {command: frame.slice(0, split).split('\n')[0], body: frame.slice(split + 2)};
        }

        function deliver(alert) {
            $rootScope.$applyAsync(function () {
                listeners.forEach(function (listener) {
                    listener(alert);
                });
            });
        }

        function connect() {
            var ws = new WebSocket(url(), ['v12.stomp']);
            socket = ws;
            buffer = '';
            ws.onopen = function () {
                send(ws, 'CONNECT', {'accept-version': '1.2', 'host': location.hostname, 'heart-beat': '0,0'});
            };
            ws.onmessage = function (event) {
                frames(event.data).forEach(function (raw) {
                    var frame = parse(raw);
                    if (frame.command === 'CONNECTED') {
                        send(ws, 'SUBSCRIBE', {'id': 'alerts', 'destination': '/topic/notifications'});
                    } else if (frame.command === 'MESSAGE') {
                        try {
                            deliver(JSON.parse(frame.body));
                        } catch (unreadable) {
                            // not an alert; ignore it
                        }
                    }
                });
            };
            ws.onclose = function () {
                socket = null;
                $timeout(connect, 5000);
            };
        }

        return {
            subscribe: function (listener) {
                listeners.push(listener);
                if (!socket) {
                    connect();
                }
                return function () {
                    listeners = listeners.filter(function (l) {
                        return l !== listener;
                    });
                };
            }
        };
    }]);
