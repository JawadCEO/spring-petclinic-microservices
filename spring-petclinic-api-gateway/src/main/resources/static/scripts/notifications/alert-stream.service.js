'use strict';

/**
 * Live visit alerts from notification-alert-service: a STOMP subscription to /topic/notifications
 * over the gateway's /ws route. Small enough to need no client library.
 * Heartbeats both ways every 10 seconds; with nothing heard for 30 seconds the connection counts as
 * dropped. A dropped connection is reopened after 5 seconds, and every (re)connection is announced,
 * so the bell can fetch what it missed.
 */
angular.module('notifications')
    .factory('AlertStream', ['$rootScope', '$timeout', '$interval', function ($rootScope, $timeout, $interval) {
        var listeners = [];
        var connectListeners = [];
        var socket = null;
        var buffer = '';
        var heartbeat = null;
        var lastHeard = 0;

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

        function notify(list, value) {
            $rootScope.$applyAsync(function () {
                list.forEach(function (listener) {
                    listener(value);
                });
            });
        }

        function startHeartbeat(ws) {
            $interval.cancel(heartbeat);
            heartbeat = $interval(function () {
                if (Date.now() - lastHeard > 30000) {
                    ws.close();
                    return;
                }
                ws.send('\n');
            }, 10000, 0, false);
        }

        function connect() {
            var ws = new WebSocket(url(), ['v12.stomp']);
            socket = ws;
            buffer = '';
            ws.onopen = function () {
                lastHeard = Date.now();
                send(ws, 'CONNECT', {'accept-version': '1.2', 'host': location.hostname, 'heart-beat': '10000,10000'});
            };
            ws.onmessage = function (event) {
                lastHeard = Date.now();
                frames(event.data).forEach(function (raw) {
                    var frame = parse(raw);
                    if (frame.command === 'CONNECTED') {
                        send(ws, 'SUBSCRIBE', {'id': 'alerts', 'destination': '/topic/notifications'});
                        startHeartbeat(ws);
                        notify(connectListeners);
                    } else if (frame.command === 'MESSAGE') {
                        try {
                            notify(listeners, JSON.parse(frame.body));
                        } catch (unreadable) {
                            // not an alert; ignore it
                        }
                    }
                });
            };
            ws.onclose = function () {
                $interval.cancel(heartbeat);
                socket = null;
                $timeout(connect, 5000);
            };
        }

        return {
            /**
             * @param listener  called with each alert
             * @param onConnect called after each (re)connection
             */
            subscribe: function (listener, onConnect) {
                listeners.push(listener);
                if (onConnect) {
                    connectListeners.push(onConnect);
                }
                if (!socket) {
                    connect();
                }
                return function () {
                    listeners = listeners.filter(function (l) {
                        return l !== listener;
                    });
                    connectListeners = connectListeners.filter(function (l) {
                        return l !== onConnect;
                    });
                };
            }
        };
    }]);
