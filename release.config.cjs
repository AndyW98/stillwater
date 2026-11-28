/**
 * semantic-release: version from Conventional Commits, CHANGELOG.md, signed APKs on a GitHub Release.
 *   feat: → minor   fix:/perf: → patch   "!" or "BREAKING CHANGE:" → major   other types → no release
 * See docs/developer/releasing.md.
 */
const types = [
  { type: 'feat', section: 'Features' },
  { type: 'fix', section: 'Bug fixes' },
  { type: 'perf', section: 'Performance' },
  { type: 'revert', section: 'Reverts' },
  { type: 'docs', section: 'Documentation', hidden: true },
  { type: 'refactor', section: 'Refactoring', hidden: true },
  { type: 'test', section: 'Tests', hidden: true },
  { type: 'build', section: 'Build', hidden: true },
  { type: 'ci', section: 'CI', hidden: true },
  { type: 'chore', section: 'Chores', hidden: true },
];

module.exports = {
  branches: ['main'],
  tagFormat: 'v${version}',
  plugins: [
    ['@semantic-release/commit-analyzer', {
      preset: 'conventionalcommits',
      releaseRules: [{ type: 'perf', release: 'patch' }, { type: 'revert', release: 'patch' }],
    }],
    ['@semantic-release/release-notes-generator', { preset: 'conventionalcommits', presetConfig: { types } }],
    ['@semantic-release/changelog', { changelogFile: 'CHANGELOG.md', changelogTitle: '# Changelog' }],
    // Stamps app/version.properties and builds signed APKs into dist/.
    ['@semantic-release/exec', { prepareCmd: './scripts/build-release.sh ${nextRelease.version}' }],
    ['@semantic-release/git', {
      assets: ['CHANGELOG.md', 'app/version.properties'],
      message: 'chore(release): ${nextRelease.version} [skip ci]\n\n${nextRelease.notes}',
    }],
    ['@semantic-release/github', {
      assets: [
        { path: 'dist/*.apk' },
        { path: 'dist/SHA256SUMS.txt', label: 'SHA-256 checksums' },
      ],
      successComment: false,
    }],
  ],
};
