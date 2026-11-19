// webpack cannot follow matter.js's runtime require(). Only noble (the controller role) is bundled.
exports.require = function bleRequire(id) {
    if (id === "@stoprocent/noble") {
        return require("@stoprocent/noble");
    }
    throw new Error(`${id} is not available in the openHAB Matter server`);
};
