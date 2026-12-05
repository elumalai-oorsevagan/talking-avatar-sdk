// Autolinking: Android only (the SDK has no iOS implementation).
module.exports = {
  dependency: {
    platforms: {
      ios: null,
      android: {
        packageImportPath: 'import io.github.elumalaioorsevagan.talkingavatar.reactnative.TalkingAvatarPackage;',
        packageInstance: 'new TalkingAvatarPackage()',
      },
    },
  },
};
