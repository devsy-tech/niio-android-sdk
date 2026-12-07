// Autolinking: Android links NiioChatPackage; iOS finds
// react-native-niio-chat.podspec.
module.exports = {
  dependency: {
    platforms: {
      android: {
        packageImportPath: 'import ai.niio.chat.reactnative.NiioChatPackage;',
        packageInstance: 'new NiioChatPackage()',
      },
    },
  },
};
