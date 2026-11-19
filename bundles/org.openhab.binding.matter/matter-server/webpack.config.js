const path = require('path');
const webpack = require('webpack');

module.exports = {
    entry: './src/app.ts',
    target: 'node', 
    externals: [
        {bufferutil: "bufferutil", "utf-8-validate": "utf-8-validate"},
        // Only used by dbus-next to find a session bus
        {x11: "x11"},
        // Exclude Bun-specific modules (we're targeting Node.js, not Bun)
        function({ request }, callback) {
            if (request && (request.startsWith('bun:') || request === 'bun')) {
                return callback(null, 'commonjs ' + request);
            }
            callback();
        }
    ],
    plugins: [
        // Ignore Bun-specific platform files since we're targeting Node.js
        new webpack.IgnorePlugin({
            resourceRegExp: /BunSqlite\.js$/,
            contextRegExp: /@matter\/nodejs\/dist\/cjs\/storage\/sqlite\/platform/
        }),
        // noble's native bindings cannot be bundled, D-Bus is used instead
        new webpack.IgnorePlugin({
            resourceRegExp: /^\.\/(hci-socket|mac|win)\/bindings$/,
            contextRegExp: /@stoprocent[\\/]noble[\\/]lib$/
        })
    ],
    module: {
        rules: [
            {
                test: /\.tsx?$/,
                use: 'ts-loader'
            },
            // Certificate list files of @matter/dcl-data, built in as strings
            {
                test: /\.jsonl$/,
                type: 'asset/source'
            }
        ]
    },
    resolve: {
        // noble loads a JSON file without its extension
        extensions: ['.tsx', '.ts', '.js', '.json'],
        // The package only exports its file loader, which reads the files from disk next to it. matter.js is
        // shipped as a single file, so its data files are imported directly.
        alias: {
            'dcl-data': path.resolve(__dirname, 'node_modules/@matter/dcl-data'),
            '@matter/nodejs-ble/require': path.resolve(__dirname, 'ble-require.js')
        }
    },
    output: {
        filename: 'matter.js', // single output JS file
        path: path.resolve(__dirname, 'dist')
    }
};
