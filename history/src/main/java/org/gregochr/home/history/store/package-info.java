/**
 * The history's database (docs/STEP-13.md section 4, "The table"; ADR-0044): what the follower hands over goes in
 * with the stream's position in one transaction. It is the only package that uses {@code java.sql}.
 */
package org.gregochr.home.history.store;
